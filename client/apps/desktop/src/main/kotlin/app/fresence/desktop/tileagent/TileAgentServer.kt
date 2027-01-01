package app.fresence.desktop.tileagent

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileWishHeld
import app.fresence.model.AppModel
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileRun
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import fresence.content.v1.TileArt
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val MAX_BODY_BYTES = 256 * 1024
internal const val TOKEN_BYTES = 32
private const val MAX_CLIENT_NAME_CHARS = 60
internal const val SESSION_BYTES = 16
private const val PATH = "/mcp"
private const val SESSION_HEADER = "Mcp-Session-Id"

private val METHODS = listOf("POST", "GET", "DELETE")

private val VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26")
private val TAKEN_PORTS = 8790..8799
private val HEARTBEAT = 5.seconds
private val HANG_UP_SHOWS = 100.milliseconds
private val COMES_BACK_IN = 2.seconds
private val WAIT_IN_QUERY = Regex("""(?:^|&)wait=(\d{1,4})(?:&|$)""")
private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
private val LOOPBACK_ORIGIN = Regex("""https?://(127\.0\.0\.1|localhost|\[::1])(:\d{1,5})?""")

private const val PARSE_ERROR = -32700
private const val INVALID_REQUEST = -32600
private const val METHOD_NOT_FOUND = -32601
private const val INVALID_PARAMS = -32602
private const val INTERNAL_ERROR = -32603

private const val OK = 200
private const val ACCEPTED = 202
private const val BAD_REQUEST = 400
private const val UNAUTHORIZED = 401
private const val FORBIDDEN = 403
private const val NOT_FOUND = 404
private const val NOT_ALLOWED = 405
private const val TOO_LARGE = 413

/** The MCP endpoint (Streamable HTTP, answers in JSON, the event stream only tells that the agent is there) through which the user's own agent makes tiles. */
internal class TileAgentServer(
    private val scope: CoroutineScope,
    private val log: Logger,
    private val bench: TileBench,
    private val config: () -> Config,
    private val editConfig: suspend ((Config) -> Config) -> Unit,
    private val version: String,
    private val runs: TileRuns,
    private val heartbeat: Duration = HEARTBEAT,
    painter: TilePainter = offscreenPainter,
    model: () -> AppModel? = { null },
    override val pictures: RequestPictureStore? = null,
    canvases: () -> Map<CanvasSlot, TileArt> = { emptyMap() },
) : TileAgentHost,
    AutoCloseable {
    /** Requests are served in `requests`; `work` holds the part of one that may be ended while its answer is still written. */
    private class Running(
        val http: HttpServer,
        val port: Int,
        @Volatile var token: String,
        val threads: ExecutorService,
        val requests: CoroutineScope,
        val work: CoroutineScope,
    ) {
        val cancellable = ConcurrentHashMap<Pair<String?, JsonElement>, Job>()

        /** The program behind each session, by its own word. */
        val clients = ConcurrentHashMap<String, String>()

        /** How many event streams each session holds open. */
        val streams = ConcurrentHashMap<String, Int>()
    }

    private val mutex = Mutex()
    private val tools = TileAgentTools(bench, log, painter, model, pictures, canvases)
    private val mutableState = MutableStateFlow<TileAgentState>(TileAgentState.Off)

    @Volatile private var running: Running? = null

    @Volatile private var closed = false

    private val following = pictures?.let { store -> scope.launch { store.follow(bench.requestIds) } }

    override val state: StateFlow<TileAgentState> = mutableState.asStateFlow()

    override val run: StateFlow<TileRun?> = runs.state

    private var goingOn: Job? = null

    suspend fun start() {
        mutex.withLock {
            val held = config()
            if (held.tile_agent_token.isNotEmpty()) serve(held.tile_agent_port, held.tile_agent_token, held.tile_agent_client)
        }
        runs.recover()?.let { startServed(it.tile, it.agent, resumed = true) }
        goingOn = scope.launch {
            combine(bench.wishChanges, runs.state, state) { _, run, server -> server is TileAgentState.Serving && run !is TileRun.Drawing }
                .filter { it }
                .collect { runs.goOn(::startServed) }
        }
    }

    private suspend fun startServed(tile: String, agent: String, resumed: Boolean) = mutex.withLock {
        val serving = state.value as? TileAgentState.Serving
        serving != null && runs.start(tile, agent, serving.url, resumed)
    }

    private suspend fun startServed(tile: String, agent: String) = startServed(tile, agent, resumed = false)

    override suspend fun connect() = mutex.withLock { link() }

    private suspend fun link() {
        val token = newSecret(TOKEN_BYTES)
        val port = freePort()
        var held = Config()
        editConfig { before ->
            held = if (before.tile_agent_token.isEmpty()) before.copy(tile_agent_token = token, tile_agent_port = port) else before
            held
        }
        serve(held.tile_agent_port, held.tile_agent_token, held.tile_agent_client)
    }

    private suspend fun connected(client: String) {
        editConfig { if (it.tile_agent_token.isEmpty()) it else it.copy(tile_agent_client = client) }
        mutableState.update { if (it is TileAgentState.Serving) it.copy(client = client) else it }
    }

    override suspend fun agents(): List<TileAgentProgram> = runs.agents()

    override suspend fun models(agent: String): TileAgentModels = runs.models(agent)

    override suspend fun pick(agent: String, model: String?, effort: String?) = runs.pick(agent, model, effort)

    override suspend fun start(tile: String, agent: String): Boolean = mutex.withLock {
        if (state.value !is TileAgentState.Serving) link()
        val serving = state.value as? TileAgentState.Serving ?: return false
        runs.start(tile, agent, serving.url)
    }

    override suspend fun stop() = runs.stop()

    suspend fun quit() = runs.quit()

    override fun said(): String = runs.said()

    override suspend fun disconnect() = mutex.withLock {
        runs.stop()
        runs.forgetWaiting()
        editConfig { it.copy(tile_agent_token = "", tile_agent_port = 0, tile_agent_client = "") }
        end()?.let { server ->
            withTimeoutOrNull(1.seconds) { server.requests.coroutineContext.job.children.toList().joinAll() }
            shut(server)
        }
        bench.unlink()
    }

    override suspend fun revoke() = mutex.withLock {
        val token = newSecret(TOKEN_BYTES)
        editConfig { if (it.tile_agent_token.isEmpty()) it else it.copy(tile_agent_token = token, tile_agent_client = "") }
        running?.let { server ->
            server.token = token
            val ofRun = runs.pass?.taken?.session
            server.cancellable.forEach { (call, job) -> if (ofRun == null || call.first != ofRun) job.cancel() }
            mutableState.update { if (it is TileAgentState.Serving) it.copy(token = token, client = null) else it }
        }
        bench.unlink()
    }

    override fun close() {
        closed = true
        following?.cancel()
        goingOn?.cancel()
        runs.close()
        end()?.let(::shut)
    }

    private fun serve(port: Int, token: String, client: String) {
        if (running != null) return
        val http = try {
            HttpServer.create(InetSocketAddress(LOOPBACK, port), 0)
        } catch (e: IOException) {
            log.warn("tile_agent_port_unavailable", cause = e)
            mutableState.value = TileAgentState.PortTaken(port)
            return
        }
        val threads = Executors.newVirtualThreadPerTaskExecutor()
        val requests = scope.childScope() + threads.asCoroutineDispatcher()
        val server = Running(http, port, token, threads, requests, scope.childScope())
        http.createContext("/") { exchange -> server.requests.launch { handle(server, exchange) } }
        http.start()
        running = server
        mutableState.value = TileAgentState.Serving("http://127.0.0.1:$port$PATH", token, client.ifEmpty { null })
        log.info("tile_agent_started")
        if (closed) end()?.let(::shut)
    }

    private fun CoroutineScope.childScope() = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))

    private fun end(): Running? {
        val server = running
        running = null
        mutableState.value = TileAgentState.Off
        server?.work?.cancel()
        return server
    }

    private fun shut(server: Running) {
        server.requests.cancel()
        server.http.stop(0)
        server.threads.shutdown()
        log.info("tile_agent_stopped")
    }

    private suspend fun handle(server: Running, exchange: HttpExchange) {
        try {
            val run = runs.pass?.takeIf { authorized(it.secret, exchange.requestHeaders.getFirst("Authorization")) }
            val refusal = refusal(server, exchange, run)
            if (refusal != null) return exchange.answer(refusal)
            // The process of a run is ours to watch, so it needs no stream to show that it is there.
            val session = exchange.session().takeIf { run == null }
            when (exchange.requestMethod) {
                "GET" -> return if (session == null) exchange.answer(NOT_ALLOWED) else stayWith(server, exchange, session)
                "DELETE" -> return exchange.answer(OK).also { session?.let { bench.left(it) } }
            }
            val body = exchange.requestBody.readNBytes(MAX_BODY_BYTES + 1)
            if (body.size > MAX_BODY_BYTES) return exchange.answer(TOO_LARGE)
            dispatch(server, exchange, body.decodeToString(), run)
        } catch (e: IOException) {
            log.info("tile_agent_client_gone", cause = e)
        } catch (e: CancellationException) {
            log.info("tile_agent_call_cancelled")
        } catch (e: Exception) {
            log.warn("tile_agent_call_failed", cause = e)
            apologize(exchange)
        } finally {
            exchange.close()
        }
    }

    private fun apologize(exchange: HttpExchange) {
        try {
            exchange.answer(OK, failure(JsonNull, INTERNAL_ERROR, "the app could not do that"))
        } catch (e: IOException) {
            log.info("tile_agent_client_gone", cause = e)
        }
    }

    private fun refusal(server: Running, exchange: HttpExchange, run: RunPass?): Int? {
        val headers = exchange.requestHeaders
        val host = headers.getFirst("Host")?.lowercase()
        val origin = headers.getFirst("Origin")?.lowercase()
        val protocol = headers.getFirst("MCP-Protocol-Version")
        return when {
            host != "127.0.0.1:${server.port}" && host != "localhost:${server.port}" -> FORBIDDEN
            origin != null && !LOOPBACK_ORIGIN.matches(origin) -> FORBIDDEN
            run == null && !authorized(server.token, headers.getFirst("Authorization")) -> UNAUTHORIZED
            exchange.requestURI.path != PATH -> NOT_FOUND
            exchange.requestMethod !in METHODS -> NOT_ALLOWED
            protocol != null && protocol !in VERSIONS -> BAD_REQUEST
            else -> null
        }
    }

    private fun authorized(token: String, header: String?): Boolean =
        header != null && MessageDigest.isEqual(header.encodeToByteArray(), "Bearer $token".encodeToByteArray())

    private suspend fun dispatch(server: Running, exchange: HttpExchange, body: String, run: RunPass?) {
        val message = try {
            Json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return exchange.answer(BAD_REQUEST, failure(JsonNull, PARSE_ERROR, "not JSON"))
        }
        if (message !is JsonObject) return exchange.answer(BAD_REQUEST, failure(JsonNull, INVALID_REQUEST, "one message a request"))
        val method = (message["method"] as? JsonPrimitive)?.content
        val id = message["id"]
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        if (method == null || id == null) {
            if (method == "notifications/cancelled") params["requestId"]?.let { server.cancellable[exchange.session(run) to it]?.cancel() }
            return exchange.answer(ACCEPTED)
        }
        when (method) {
            "initialize" -> greet(server, exchange, id, params, ofRun = run != null)
            "ping" -> exchange.answer(OK, result(id, JsonObject(emptyMap())))
            "tools/list" -> exchange.answer(OK, result(id, buildJsonObject { put("tools", if (run == null) toolList else runToolList) }))
            "tools/call" -> call(server, exchange, id, params, run)
            else -> exchange.answer(OK, failure(id, METHOD_NOT_FOUND, "unknown method"))
        }
    }

    private suspend fun greet(server: Running, exchange: HttpExchange, id: JsonElement, params: JsonObject, ofRun: Boolean) {
        val session = newSecret(SESSION_BYTES)
        clientName(params)?.let {
            server.clients[session] = it
            if (!ofRun) connected(it)
        }
        exchange.responseHeaders[SESSION_HEADER] = session
        exchange.answer(OK, result(id, initialize(params, ofRun)))
    }

    private fun clientName(params: JsonObject): String? =
        ((params["clientInfo"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content?.take(MAX_CLIENT_NAME_CHARS)

    private fun initialize(params: JsonObject, ofRun: Boolean): JsonObject {
        val asked = (params["protocolVersion"] as? JsonPrimitive)?.content
        return buildJsonObject {
            put("protocolVersion", asked?.takeIf { it in VERSIONS } ?: VERSIONS.first())
            putJsonObject("capabilities") { putJsonObject("tools") {} }
            putJsonObject("serverInfo") {
                put("name", "fresence")
                put("version", version)
            }
            val first = if (ofRun) "tile_list" else WISHES_TOOL
            put(
                "instructions",
                "Makes the live tiles on the user's card, and whole cards of them. " +
                    "Start with $first, tile_guide before writing a tile and $CARD_GUIDE_TOOL before making a card. " +
                    "A request with no kind takes $KIND_TOOL first. " +
                    "$CARD_LOOK_TOOL shows you the user's card with the values on it.",
            )
        }
    }

    private suspend fun call(server: Running, exchange: HttpExchange, id: JsonElement, params: JsonObject, run: RunPass?) {
        val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val client = exchange.session()?.let(server.clients::get)
        val session = exchange.session(run)
        run?.let(runs::called)
        bench.called(client, session)
        if (name == WISHES_TOOL && run == null) return wishes(server, exchange, id, arguments)
        val work = server.cancellable(session to id, run?.work ?: server.work) {
            tools.call(name, arguments, session, run, userWait(exchange.longestWait())) { runs.look(it, run, client) }
        }
        suspend fun answered(answer: ToolResult?): JsonObject {
            run?.let(runs::called)
            bench.called(client, session)
            return answer?.let { result(id, content(it)) } ?: failure(id, INVALID_PARAMS, "unknown tool")
        }
        if (withTimeoutOrNull(heartbeat) { work.join() } != null) return exchange.answer(OK, answered(work.await()))
        exchange.answerSlowly(work) { catchNonCancel({ unanswered(id, it) }) { answered(work.await()) } }
    }

    private fun unanswered(id: JsonElement, cause: Exception): JsonObject {
        if (cause is CancellationException) return failure(id, INTERNAL_ERROR, "the call was ended")
        log.warn("tile_agent_call_failed", cause = cause)
        return failure(id, INTERNAL_ERROR, "the app could not do that")
    }

    /** For a call that waits for the user: the headers and the beats keep the program from giving it up. */
    private suspend fun HttpExchange.answerSlowly(work: Job, message: suspend () -> JsonObject) {
        try {
            responseHeaders["Content-Type"] = "application/json"
            sendResponseHeaders(OK, 0)
            responseBody.use { out ->
                do {
                    out.write('\n'.code)
                    out.flush()
                } while (withTimeoutOrNull(heartbeat) { work.join() } == null)
                out.write(message().toString().encodeToByteArray())
            }
        } finally {
            work.cancel()
        }
    }

    private fun <T> Running.cancellable(call: Pair<String?, JsonElement>, work: CoroutineScope = this.work, block: suspend () -> T): Deferred<T> {
        val started = work.async(start = CoroutineStart.LAZY) { block() }
        cancellable[call] = started
        started.invokeOnCompletion { cancellable.remove(call, started) }
        started.start()
        return started
    }

    /**
     * The answer may be minutes away, so it starts at once and is kept alive by blank lines, which are valid before JSON.
     * A write that fails is how a client that hung up shows, and what it took goes back.
     */
    private suspend fun wishes(server: Running, exchange: HttpExchange, id: JsonElement, arguments: JsonObject) {
        var taken = emptyList<TileWishHeld>()
        var delivered = false
        exchange.responseHeaders["Content-Type"] = "application/json"
        exchange.sendResponseHeaders(OK, 0)
        val out = exchange.responseBody
        fun beat() {
            out.write('\n'.code)
            out.flush()
        }
        val session = exchange.session()
        val dropped = bench.takenBack(session)
        val wait = if (dropped.isEmpty()) wishWait(arguments, exchange.longestWait()) else Duration.ZERO
        val work = server.cancellable(session to id) { bench.wishes(wait, session).also { taken = it } }
        try {
            while (withTimeoutOrNull(heartbeat) { work.join() } == null) beat()
            val message = if (work.isCancelled) {
                failure(id, INTERNAL_ERROR, "the call was ended")
            } else {
                beat()
                delay(HANG_UP_SHOWS)
                beat()
                result(id, content(tools.wishes(work.await(), wait, dropped)))
            }
            out.write(message.toString().encodeToByteArray())
            out.close()
            delivered = !work.isCancelled
        } finally {
            if (!delivered) {
                withContext(NonCancellable) {
                    work.cancelAndJoin()
                    bench.putBack(taken.map { it.tile })
                }
            }
        }
    }

    /**
     * The stream an agent's program keeps open while it runs. Nothing is sent on it but comments: a write that fails shows
     * that the program is gone, and one that lost only the connection opens the next stream at once.
     */
    private suspend fun stayWith(server: Running, exchange: HttpExchange, session: String) {
        exchange.responseHeaders["Content-Type"] = "text/event-stream"
        exchange.responseHeaders["Cache-Control"] = "no-cache"
        exchange.sendResponseHeaders(OK, 0)
        server.streams.merge(session, 1, Int::plus)
        val opened = server.token
        try {
            val out = exchange.responseBody
            while (server.token == opened) {
                repeat(2) {
                    out.write(":\n\n".encodeToByteArray())
                    out.flush()
                    delay(HANG_UP_SHOWS)
                }
                delay(heartbeat)
            }
        } finally {
            server.streams.computeIfPresent(session) { _, open -> (open - 1).takeIf { it > 0 } }
            server.work.launch {
                delay(COMES_BACK_IN)
                if (!server.streams.containsKey(session)) bench.left(session)
            }
        }
    }

    private fun content(answer: ToolResult) = buildJsonObject {
        putJsonArray("content") {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", answer.text)
                },
            )
            answer.image?.let { png ->
                addJsonObject {
                    put("type", "image")
                    put("data", Base64.encode(png))
                    put("mimeType", "image/png")
                }
            }
            answer.pictures.forEach { picture ->
                addJsonObject {
                    put("type", "text")
                    put("text", picture.label)
                }
                addJsonObject {
                    put("type", "image")
                    put("data", Base64.encode(picture.webp))
                    put("mimeType", PICTURE_MIME)
                }
            }
        }
        put("isError", answer.failed)
    }

    private fun result(id: JsonElement, result: JsonObject) = envelope(id) { put("result", result) }

    private fun failure(id: JsonElement, code: Int, message: String) = envelope(id) {
        putJsonObject("error") {
            put("code", code)
            put("message", message)
        }
    }

    private fun envelope(id: JsonElement, fill: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        fill()
    }

    /** Keeps the request ids of two agents apart; nothing else hangs on it, so one from an earlier run is fine. */
    private fun HttpExchange.session(): String? = requestHeaders.getFirst(SESSION_HEADER)

    private fun HttpExchange.session(run: RunPass?): String? = if (run == null) session() else run.taken.session

    private fun HttpExchange.longestWait(): Duration? = WAIT_IN_QUERY.find(requestURI.query.orEmpty())?.groupValues?.get(1)?.toInt()?.seconds

    private fun HttpExchange.answer(status: Int, message: JsonObject? = null) {
        if (status == NOT_ALLOWED) responseHeaders["Allow"] = METHODS.joinToString()
        if (message == null) return sendResponseHeaders(status, -1)
        val bytes = message.toString().encodeToByteArray()
        responseHeaders["Content-Type"] = "application/json"
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun freePort(): Int = generateSequence { ServerSocket(0, 1, LOOPBACK).use { it.localPort } }.first { it !in TAKEN_PORTS }
}

internal fun newSecret(bytes: Int): String = ByteArray(bytes).also(SecureRandom()::nextBytes).toHexString()
