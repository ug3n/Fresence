package app.fresence.client

import app.fresence.client.catalog.OpenMeteo
import app.fresence.client.catalog.WeatherUrls
import app.fresence.client.collect.Collector
import app.fresence.client.crypto.Argon2id
import app.fresence.client.crypto.BouncyCastleArgon2id
import app.fresence.client.integrations.KeyProvider
import app.fresence.client.media.ClipThumbnails
import app.fresence.client.media.ClipTrimmer
import app.fresence.client.refresh.RefreshSetup
import app.fresence.client.rpc.DEFAULT_READ_TIMEOUT
import app.fresence.client.rpc.TracedLogger
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.DEFAULT_JOIN_ANSWER_WAIT
import app.fresence.client.runtime.DEFAULT_LINK_POLL
import app.fresence.client.runtime.DEFAULT_PUBLISH_GAP
import app.fresence.client.runtime.DEFAULT_RECORD_COPY_WAIT
import app.fresence.client.runtime.DEFAULT_SENDS_PER_LEAF
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.SystemClock
import app.fresence.client.stickers.EXCHANGE_LIFE_ONCE_SEEN
import app.fresence.client.store.Stores
import app.fresence.client.tiles.TileShell
import app.fresence.model.DeviceId
import app.fresence.model.DeviceInfo
import app.fresence.model.DeviceName
import app.fresence.model.MediaRef
import com.squareup.wire.GrpcClient
import fresence.content.v1.DeviceKind
import fresence.content.v1.Layout
import fresence.delivery.v1.DeliveryServiceClient
import fresence.health.v1.CheckRequest
import fresence.health.v1.CheckResponse
import fresence.health.v1.HealthServiceClient
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.SessionServiceClient
import fresence.media.v1.MediaServiceClient
import fresence.rooms.v1.RoomServiceClient
import jdk.net.ExtendedSocketOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.ByteString.Companion.toByteString
import org.junit.Assume
import org.junit.rules.ExternalResource
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val QUICK_LINK_POLL = 250.milliseconds
private val QUICK_RECORD_COPY_WAIT = 100.milliseconds

// A running tools/run/server stand instead of a server of the harness's own: url is the origin the stand signs for
// (http://10.0.2.2:<port>), which the host cannot reach, so proxy (host:port of the CONNECT relay of tools/run/desktop)
// goes into the http.proxyHost and http.proxyPort of the JVM while the harness runs.
private fun freePort(): Int = ServerSocket(0).use { it.localPort }

class ExternalStand(val url: String, val proxy: String?) {
    companion object {
        fun fromEnv(): ExternalStand? = System.getenv("FRESENCE_STAND_URL")?.takeIf { it.isNotBlank() }
            ?.let { ExternalStand(it, System.getenv("FRESENCE_STAND_PROXY")?.takeIf(String::isNotBlank)) }
    }
}

class NextHarness(
    private val extraEnv: Map<String, String> = emptyMap(),
    private val stand: ExternalStand? = null,
    private val pickPort: () -> Int = ::freePort,
    private val wrapNats: (List<String>) -> List<String> = { it },
    val pace: Pace = Pace.Real,
    private val spreadSources: Boolean = false,
    private val quick: Boolean = false,
    private val publishGap: Duration = DEFAULT_PUBLISH_GAP,
) : ExternalResource(),
    AutoCloseable {
    private val dir: File = memoryDir("fresence-next")
    private val log = File(dir, "fresence-next.log")
    private val natsLog = File(dir, "nats.log")
    private var env: Map<String, String> = emptyMap()
    private var nats: Process? = null
    private var server: Process? = null
    private var relay: Relay? = null
    private val spread = spreadSources || quick
    private val serverHost = if (spread) SpreadDial.SERVER else InetAddress.getLoopbackAddress()

    val http: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))
        .connectTimeout(2, TimeUnit.SECONDS)
        .build()

    lateinit var url: String
        private set

    private val grpc: GrpcClient by lazy { GrpcClient.Builder().client(http).baseUrl(url).build() }

    val accounts: AccountServiceClient by lazy { grpc.create(AccountServiceClient::class) }
    val sessions: SessionServiceClient by lazy { grpc.create(SessionServiceClient::class) }
    val health: HealthServiceClient by lazy { grpc.create(HealthServiceClient::class) }
    private val probe: HealthServiceClient by lazy {
        val probing = http.newBuilder().callTimeout(PROBE_SECONDS, TimeUnit.SECONDS).build()
        GrpcClient.Builder().client(probing).baseUrl(url).build().create(HealthServiceClient::class)
    }

    private val devices = CopyOnWriteArrayList<TestDevice>()

    fun device(
        name: String,
        start: Boolean = true,
        platform: String = "desktop-linux",
        version: String = "1.0.0",
        clock: CoreClock = SystemClock,
        home: TestHome = TestHome(),
        weatherUrls: WeatherUrls = OpenMeteo,
        publicSourceRandom: Random = Random.Default,
        refresh: RefreshSetup = RefreshSetup(),
        thumbnails: ClipThumbnails? = null,
        trimmer: ClipTrimmer? = null,
        photos: PhotoEncoder? = null,
        keyProviders: Map<String, KeyProvider>? = null,
        collector: Collector? = null,
        starterLayout: suspend (DeviceId) -> Layout? = { null },
        starterLayouts: suspend (DeviceId) -> List<Layout> = { listOfNotNull(starterLayout(it)) },
        wrapMediaHttp: (OkHttpClient) -> OkHttpClient = { it },
        readTimeout: java.time.Duration = DEFAULT_READ_TIMEOUT,
        wrapMediaService: (MediaServiceClient) -> MediaServiceClient = { it },
        wrapAccountService: (AccountServiceClient) -> AccountServiceClient = { it },
        wrapFeedService: (DeliveryServiceClient) -> DeliveryServiceClient = { it },
        wrapStream: (DeliveryServiceClient) -> DeliveryServiceClient = { it },
        argon2: Argon2id = BouncyCastleArgon2id(),
        wrapRoomService: (RoomServiceClient) -> RoomServiceClient = { it },
        wrapSessionService: (SessionServiceClient) -> SessionServiceClient = { it },
        afterMlsWrite: () -> Unit = {},
        origin: String? = null,
        sendsPerLeaf: Long = DEFAULT_SENDS_PER_LEAF,
        dispatchers: CoreDispatchers = CoreDispatchers.Default,
        tileShell: TileShell? = null,
        joinAnswerWait: Duration = DEFAULT_JOIN_ANSWER_WAIT,
        exchangeLifeOnceSeen: ClosedRange<Duration> = EXCHANGE_LIFE_ONCE_SEEN,
        wrapExchangePhotos: (Flow<List<MediaRef>?>) -> Flow<List<MediaRef>?> = { it },
        recordCopyWait: Duration = if (quick) QUICK_RECORD_COPY_WAIT else DEFAULT_RECORD_COPY_WAIT,
        zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
        tileDrawingGap: () -> Duration = CoreGraph().tileDrawingGap,
    ): TestDevice {
        val log = RecordingLogger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val linkPoll = if (quick) QUICK_LINK_POLL else DEFAULT_LINK_POLL
        val traced = TracedLogger(log)
        val coreEnv = CoreEnv(
            scope, dispatchers, clock, traced, pace = pace, linkPoll = linkPoll, sendsPerLeaf = sendsPerLeaf, publishGap = publishGap,
            joinAnswerWait = joinAnswerWait, recordCopyWait = recordCopyWait, zone = zone,
        )
        val stores = Stores.open(coreEnv, home.dir, mediaDir = home.mediaDir, afterMlsWrite = afterMlsWrite) { home.key }
        val info = DeviceInfo(DeviceName(name), DeviceKind.DEVICE_KIND_DESKTOP)
        val platformInfo = CorePlatform(platform, version, null, info, origin ?: url, home.mediaDir, tileShell)
        val core = Core(
            coreEnv,
            stores,
            platformInfo,
            collector = collector,
            thumbnails = thumbnails,
            trimmer = trimmer,
            photos = photos,
            starterLayouts = starterLayouts,
            graph = CoreGraph(
                weatherUrls = weatherUrls, publicSourceRandom = publicSourceRandom, refresh = refresh, keyProviders = keyProviders,
                wrapAccountService = wrapAccountService, wrapRoomService = wrapRoomService, wrapSessionService = wrapSessionService,
                wrapFeedService = wrapFeedService, wrapStream = wrapStream,
                wrapMediaHttp = wrapMediaHttp, wrapMediaService = wrapMediaService, readTimeout = readTimeout, argon2 = argon2,
                exchangeLifeOnceSeen = exchangeLifeOnceSeen,
                wrapExchangePhotos = wrapExchangePhotos,
                tileDrawingGap = tileDrawingGap,
            ),
        )
        if (start) core.start()
        return TestDevice(name, core, log, scope, home).also { devices += it }
    }

    fun problems(): String = devices.problems()

    suspend fun stopDevices() {
        devices.filter(TestDevice::running).forEach { it.stop() }
        devices.clear()
    }

    suspend fun people(vararg names: String): List<TestDevice> {
        val made = names.map { device(it) }
        coroutineScope { made.mapIndexed { i, device -> async { device.createAccount(names[i]) } }.awaitAll() }
        return made
    }

    // Closes every connection between the devices and the server: open streams end mid-message, the server stays.
    fun cutConnections() {
        relay?.cut()
    }

    // No device reaches the server while offline: open connections end and new ones are refused.
    fun setOffline(offline: Boolean) {
        relay?.block(offline)
    }

    // Cuts every connection once the clients have sent this many more bytes, so an upload breaks halfway.
    fun cutAfterSending(bytes: Long) {
        relay?.cutAfter(bytes)
    }

    // Cuts the connection instead of passing on the next `count` replies of 201 Created, which only a tus create
    // answers: the server has made the upload, the client never learns where.
    fun dropCreatedReplies(count: Int) {
        relay?.dropCreated(count)
    }

    fun serverLog(): List<String> = log.readLines()

    fun sql(statements: String): String {
        val process = ProcessBuilder(testEnvScript, "sql", checkNotNull(env[TEST_ENV_ID]), statements)
            .redirectErrorStream(true)
            .start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "psql failed on $statements: $out" }
        return out.trim()
    }

    // What an operator's restore of the feed tables does: the ops and heads are replaced and the feed epoch changes.
    // Rooms and members stay. Devices notice at their next subscribe.
    fun restoreFeed() {
        sql("TRUNCATE delivery.feed_ops, delivery.feed_heads; UPDATE delivery.feed_epoch SET epoch = epoch % 1000000 + 1")
    }

    // What the 90-day expiry of the delivery service does: log entries of one group are gone but the last ones, the group record stays.
    fun expireLog(group: ByteArray, keepLast: Int) {
        val hex = group.toByteString().hex()
        val head = "(SELECT head_seq FROM rooms.groups WHERE id = rooms.log.group_id)"
        val gone = "DELETE FROM rooms.log WHERE group_id = decode('$hex', 'hex') AND seq <= $head - $keepLast RETURNING seq"
        sql(
            "WITH gone AS ($gone) UPDATE rooms.groups SET expired_seq = greatest(expired_seq, (SELECT coalesce(max(seq), 0) FROM gone)) " +
                "WHERE id = decode('$hex', 'hex')",
        )
    }

    fun pushToken(device: app.fresence.model.DeviceId): String =
        sql("SELECT token FROM delivery.push_targets WHERE device_id = decode('${device.bytes.hex()}', 'hex')")

    fun start() {
        Assume.assumeTrue("no server in this tree, scenario skipped", stand != null || System.getProperty("fresence.next-dir") != null)
        if (stand != null) {
            url = stand.url
            stand.proxy?.let(::routeThrough)
            awaitServing()
            return
        }
        env = testEnv()
        val front = (if (spread) Relay(SpreadDial()::dial, quick) else Relay()).also { relay = it }
        url = "http://127.0.0.1:${front.port}"
        var attempt = 1
        while (true) {
            try {
                launchOwn(front)
                awaitServing()
                return
            } catch (e: IllegalStateException) {
                if (attempt >= START_ATTEMPTS || !portTaken()) throw e
                attempt++
                server?.stop()
                nats?.stop()
                http.connectionPool.evictAll()
            }
        }
    }

    private fun launchOwn(front: Relay) {
        val port = pickPort()
        val natsPort = pickPort()
        front.target = port
        nats = launch(
            natsLog,
            emptyMap(),
            *wrapNats(listOf("$nextDir/nats-server", "-js", "-a", "127.0.0.1", "-p", "$natsPort", "-sd", File(dir, "jetstream").absolutePath)).toTypedArray(),
        )
        awaitNatsReady()
        server = launch(
            log,
            env - TEST_ENV_ID + mapOf(
                "FRESENCE_ADDR" to "${serverHost.hostAddress}:$port",
                "FRESENCE_ORIGIN" to url,
                "FRESENCE_NATS_URL" to "nats://127.0.0.1:$natsPort",
                "FRESENCE_MEDIA_URL_SECRET" to "harness-media-url-secret",
                "FRESENCE_REGISTRATION_LIMIT" to "1000",
                "FRESENCE_CARD_PUBLISH_RATE" to "3",
                "FRESENCE_COMMIT_GAP" to "100ms",
                "FRESENCE_LOG_LEVEL" to "error",
            ) + extraEnv,
            "$nextDir/fresence-server",
        )
    }

    private fun portTaken(): Boolean = listOf(log, natsLog).any { it.exists() && PORT_TAKEN in it.readText() }

    override fun before() = start()

    override fun after() = close()

    override fun close() {
        runBlocking { stopDevices() }
        relay?.close()
        server?.stop()
        nats?.stop()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        restoreProxy?.invoke()
        env[TEST_ENV_ID]?.let { runTestEnv("drop", it) }
        dir.deleteRecursively()
    }

    private var restoreProxy: (() -> Unit)? = null

    private fun routeThrough(proxy: String) {
        val keys = listOf("http.proxyHost", "http.proxyPort", "http.nonProxyHosts")
        val before = keys.associateWith { System.getProperty(it) }
        System.setProperty("http.proxyHost", proxy.substringBefore(':'))
        System.setProperty("http.proxyPort", proxy.substringAfter(':'))
        System.setProperty("http.nonProxyHosts", "localhost|127.*|[::1]")
        restoreProxy = { before.forEach { (key, value) -> if (value == null) System.clearProperty(key) else System.setProperty(key, value) } }
    }

    fun <T> awaitOutside(what: String, timeout: Duration, read: () -> T, done: (T) -> Boolean): T {
        val deadline = System.nanoTime() + timeout.inWholeNanoseconds
        while (true) {
            val last = read()
            if (done(last)) return last
            check(System.nanoTime() < deadline) { "$what is $last after $timeout" }
            Thread.sleep(OUTSIDE_POLL_MILLIS)
        }
    }

    // The server's bus connects once at start and exits when nats does not answer yet.
    private fun awaitNatsReady() = awaitStart(
        ready = { natsLog.exists() && NATS_READY in natsLog.readText() },
        alive = { check(nats?.isAlive == true) { "nats-server exited: ${natsLog.readText()}" } },
        late = { "nats-server did not start: ${natsLog.readText()}" },
    )

    private fun awaitServing() = awaitStart(
        ready = ::serving,
        alive = {
            check(stand != null || nats?.isAlive == true) { "nats-server exited: ${natsLog.readText()}" }
            check(stand != null || server?.isAlive == true) { "fresence-server exited: ${log.readText()}" }
        },
        late = { "fresence-server did not start: ${if (stand != null) url else log.readText()}" },
    )

    private fun awaitStart(ready: () -> Boolean, alive: () -> Unit, late: () -> String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(START_TIMEOUT_SECONDS)
        while (!ready()) {
            alive()
            check(System.nanoTime() < deadline, late)
            Thread.sleep(POLL_MILLIS)
        }
    }

    private fun serving(): Boolean = try {
        probe.Check().executeBlocking(CheckRequest()).status == CheckResponse.Status.STATUS_SERVING
    } catch (_: IOException) {
        false
    }

    private fun testEnv(): Map<String, String> = runTestEnv().lines().filter { "=" in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun launch(output: File, environment: Map<String, String>, vararg command: String): Process = ProcessBuilder(*command).apply {
        environment().putAll(environment)
        redirectErrorStream(true)
        redirectOutput(output)
    }.start()

    companion object {
        private const val TEST_ENV_ID = "FRESENCE_TEST_ENV_ID"
        private const val START_ATTEMPTS = 5
        private const val PORT_TAKEN = "address already in use"
        private const val NATS_READY = "Server is ready"
        private const val START_TIMEOUT_SECONDS = 30L
        private const val POLL_MILLIS = 50L
        private const val PROBE_SECONDS = 3L
        private const val OUTSIDE_POLL_MILLIS = 500L
        private const val STOP_SECONDS = 10L

        private val nextDir by lazy { checkNotNull(System.getProperty("fresence.next-dir")) { "system property fresence.next-dir is not set" } }
        private val testEnvScript by lazy { checkNotNull(System.getProperty("fresence.test-env")) { "system property fresence.test-env is not set" } }

        private fun Process.stop() {
            destroy()
            if (!waitFor(STOP_SECONDS, TimeUnit.SECONDS)) destroyForcibly()
        }

        private fun runTestEnv(vararg args: String): String {
            val process = ProcessBuilder(testEnvScript, *args).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            val out = process.inputStream.bufferedReader().readText()
            check(process.waitFor() == 0) { "test-env ${args.joinToString(" ")} failed" }
            return out
        }
    }
}

// The server limits sign-ins to 1 a second per source address, so each connection upstream leaves from the next
// address of 127.0.0.0/8 and a class of scenarios is not paced by one bucket. The server listens on SERVER, not on
// 127.0.0.1: WSL in mirrored networking routes TCP to 127.0.0.1 through loopback0 (MTU 1500) while the reply to another
// 127/8 address goes over lo, and a full-size segment of such a connection is retransmitted unacknowledged until the
// call times out. Between two addresses other than 127.0.0.1 both directions stay on lo.
private class SpreadDial {
    private val next = AtomicInteger()

    fun dial(port: Int): Socket {
        val socket = Socket()
        try {
            socket.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, (FIRST_SOURCE + next.getAndIncrement() % SOURCES).toByte())), 0))
            socket.connect(InetSocketAddress(SERVER, port))
            return socket
        } catch (e: IOException) {
            socket.close()
            throw e
        }
    }

    companion object {
        private const val FIRST_SOURCE = 2
        private const val SOURCES = 64
        val SERVER: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 250.toByte()))
    }
}

class Relay(private val dial: (Int) -> Socket = { Socket(InetAddress.getLoopbackAddress(), it) }, private val quick: Boolean = false) : AutoCloseable {
    @Volatile
    var target: Int = 0

    private var listener = firstListener()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()

    private val sent = MutableStateFlow(0L)
    private val limit = MutableStateFlow(NO_LIMIT)
    private val drops = MutableStateFlow(0)

    val port: Int = listener.localPort

    @Volatile
    private var blocked = false

    @Volatile
    private var closed = false

    init {
        accept(listener)
    }

    private fun accept(on: ServerSocket) {
        thread(isDaemon = true, name = "relay-accept") {
            while (!on.isClosed) {
                val client = try {
                    on.accept()
                } catch (_: IOException) {
                    return@thread
                }
                client.tcpNoDelay = true
                sockets += client
                if (blocked || closed) {
                    drop(client)
                    continue
                }
                val upstream = try {
                    dial(target)
                } catch (_: IOException) {
                    drop(client)
                    continue
                }
                upstream.tcpNoDelay = true
                sockets += upstream
                if (client.isClosed || closed) {
                    drop(upstream)
                    continue
                }
                pipe(client, upstream, counted = true)
                pipe(upstream, client, counted = false)
            }
        }
    }

    fun cut() {
        sockets.toTypedArray().forEach(::drop)
    }

    @Synchronized
    fun block(on: Boolean) {
        blocked = on
        if (on) {
            listener.close()
            cut()
        } else if (listener.isClosed && !closed) {
            listener = relisten(port)
            accept(listener)
        }
    }

    fun cutAfter(bytes: Long) {
        sent.value = 0L
        limit.value = bytes
    }

    fun dropCreated(count: Int) {
        drops.value = count
    }

    @Synchronized
    override fun close() {
        closed = true
        listener.close()
        cut()
    }

    private fun pipe(from: Socket, to: Socket, counted: Boolean) {
        thread(isDaemon = true, name = "relay-pipe") {
            try {
                val buffer = ByteArray(PIPE_BUFFER)
                val input = from.getInputStream()
                val output = to.getOutputStream()
                while (true) {
                    if (quick) ackAtOnce(from)
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (!counted && drops.value > 0 && isCreatedReply(buffer, read) && drops.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                        cut()
                        break
                    }
                    output.write(buffer, 0, read)
                    output.flush()
                    if (counted && read > 0) {
                        val max = limit.value
                        if (max != NO_LIMIT && sent.updateAndGet { it + read } >= max && limit.compareAndSet(max, NO_LIMIT)) cut()
                    }
                }
            } catch (_: IOException) {
                Unit
            } finally {
                drop(from)
                drop(to)
            }
        }
    }

    // A client that sends the headers and the body of a call as two writes waits out the 40 ms delayed ACK of this
    // relay before the second one goes. The kernel drops the option after each ACK, so it is set before every read.
    private fun ackAtOnce(socket: Socket) {
        if (QUICK_ACK in socket.supportedOptions()) socket.setOption(QUICK_ACK, true)
    }

    // The Huffman literal "201" of the ":status" header in an HTTP/2 headers frame; it follows the name index byte.
    private fun isCreatedReply(buffer: ByteArray, length: Int): Boolean = (1..length - CREATED_STATUS.size).any { at ->
        buffer[at - 1].toInt() in STATUS_NAME_INDEXES && CREATED_STATUS.indices.all { buffer[at + it] == CREATED_STATUS[it] }
    }

    // A blocked relay closes its listener and binds the same port again when unblocked. A port from the kernel's
    // ephemeral range could meanwhile become the local end of an outgoing connection, so it comes from below it.
    private fun firstListener(): ServerSocket {
        repeat(PORT_TRIES) {
            try {
                return listen(FIXED_PORTS.random())
            } catch (_: BindException) {
                Unit
            }
        }
        error("relay_port_unavailable")
    }

    private fun relisten(port: Int): ServerSocket {
        repeat(PORT_TRIES - 1) {
            try {
                return listen(port)
            } catch (_: BindException) {
                Thread.sleep(REBIND_PAUSE_MS)
            }
        }
        return listen(port)
    }

    private fun listen(port: Int): ServerSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port), BACKLOG)
    }

    private fun drop(socket: Socket) {
        sockets -= socket
        try {
            socket.close()
        } catch (_: IOException) {
            Unit
        }
    }

    private companion object {
        const val NO_LIMIT = -1L
        val STATUS_NAME_INDEXES = 0x48..0x4e
        val CREATED_STATUS = byteArrayOf(0x82.toByte(), 0x10, 0x03)
        val QUICK_ACK = ExtendedSocketOptions.TCP_QUICKACK
        const val BACKLOG = 50
        const val PORT_TRIES = 20
        const val REBIND_PAUSE_MS = 50L
        val FIXED_PORTS = 10_000 until 32_768
        const val PIPE_BUFFER = 8192
    }
}
