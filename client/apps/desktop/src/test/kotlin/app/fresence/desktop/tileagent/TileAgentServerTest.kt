package app.fresence.desktop.tileagent

import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileShell
import app.fresence.desktop.api.await
import app.fresence.desktop.tempDir
import app.fresence.model.AccountContent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.RequestPicture
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileAgentStatus
import app.fresence.model.tileVersions
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileProgram
import fresence.local.v1.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.io.path.exists
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CLOCK_ROW = """{"row":[{"kind":"clock","col":0,"row":0,"cols":1,"rows":1}],"detail":[]}"""

internal const val OLD_DRAWS = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"

/** The same tile for a journey, whose apps are development builds. */
internal const val DRAWS = "tile({ api: 2, name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"

internal class Lines : Logger {
    val all = CopyOnWriteArrayList<String>()

    override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record(event, fields, cause)

    override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record(event, fields, cause)

    override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record(event, fields, cause)

    override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = record(event, fields, cause)

    private fun record(event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) {
        all += "$event ${fields.toList()} $cause"
    }
}

internal class Answer(val status: Int, val body: String, private val head: String) {
    val session get() = Regex("(?i)mcp-session-id: (\\S+)").find(head)!!.groupValues[1]
    val json get() = Json.parseToJsonElement(joined().let { it.substring(it.indexOf('{'), it.lastIndexOf('}') + 1) }).jsonObject
    val result get() = json.getValue("result").jsonObject
    private val content get() = result.getValue("content").jsonArray.map { it.jsonObject }
    val text get() = content.first().getValue("text").jsonPrimitive.content
    val png get() = content.firstOrNull { it.mime == "image/png" }?.let { it.data() }
    val types get() = content.map { it.getValue("type").jsonPrimitive.content }

    private fun joined() = if ("chunked" in head.lowercase()) body.split("\r\n").filterIndexed { at, _ -> at % 2 == 1 }.joinToString("") else body

    /** Each reference picture with the text block in front of it. */
    val references get() = content.zipWithNext().filter { (_, block) -> block.mime == "image/webp" }
        .map { (label, block) -> label.getValue("text").jsonPrimitive.content to block.data().toList() }

    private val JsonObject.mime get() = get("mimeType")?.jsonPrimitive?.content

    private fun JsonObject.data() = Base64.decode(getValue("data").jsonPrimitive.content)
}

private val TileAgentState.Serving.port get() = URI(url).port

internal abstract class ServedAgent {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    protected val log = Lines()
    protected val account = MutableStateFlow<AccountContent?>(AccountContent())
    protected val config = MutableStateFlow(Config())
    protected val time = TestCoroutineScheduler()
    private val env = CoreEnv(scope, CoreDispatchers.of(Dispatchers.Default), TestClock(time), log)
    protected val bench = TileBench(
        env,
        account,
        { emptySet() },
        { "device".encodeUtf8() },
        { block -> account.update { block(it!!) } },
        shell = TileShell { _, _ -> "5" },
    )

    /** What the user says to a shell line an agent waits with. */
    @Volatile protected var allows = false
    protected val runs = TileRuns(env, bench, { config.value }, { config.update(it) }, tempDir("fresence-tile-run"), AgentSearch(programs = emptyList()))
    protected val pictures = RequestPictureStore(tempDir("fresence-pictures"), Dispatchers.IO, log, bench::requestIdsNow)
    protected val server =
        TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs, heartbeat = 50.milliseconds, pictures = pictures)

    protected val serving get() = assertIs<TileAgentState.Serving>(server.state.value)

    @AfterTest
    fun close() {
        server.close()
        scope.cancel()
    }

    protected fun connect() {
        scope.launch { bench.lines.asked.filterNotNull().collect { bench.lines.answer(it.tile, it.line, allows) } }
        runBlocking { server.connect() }
    }

    protected fun open(
        body: String,
        method: String = "POST",
        port: Int = serving.port,
        host: String = "127.0.0.1:$port",
        token: String = serving.token,
        authorization: String? = "Bearer $token",
        headers: List<String> = emptyList(),
    ): Socket {
        val bytes = body.encodeToByteArray()
        val head = listOfNotNull(
            "$method /mcp HTTP/1.1",
            "Host: $host",
            authorization?.let { "Authorization: $it" },
            "Content-Type: application/json",
            "Content-Length: ${bytes.size}",
            "Connection: close",
        ) + headers
        val socket = Socket(InetAddress.getByName("127.0.0.1"), port)
        socket.soTimeout = 20_000
        socket.getOutputStream().write((head.joinToString("\r\n") + "\r\n\r\n").encodeToByteArray() + bytes)
        return socket
    }

    protected fun Socket.answer(): Answer = use {
        val raw = it.getInputStream().readBytes().decodeToString()
        Answer(raw.substringAfter(" ").take(3).toInt(), raw.substringAfter("\r\n\r\n"), raw.substringBefore("\r\n\r\n"))
    }

    protected fun request(method: String, params: String = "{}") = """{"jsonrpc":"2.0","id":7,"method":"$method","params":$params}"""

    protected fun call(tool: String, arguments: String = "{}", headers: List<String> = emptyList()) =
        open(request("tools/call", """{"name":"$tool","arguments":$arguments}"""), headers = headers)
}

internal class TileAgentServerTest : ServedAgent() {
    private val wishes get() = account.value!!.tile_wishes

    private fun awaitTaken() = runBlocking { withTimeout(10.seconds) { account.first { it!!.tile_wishes.values.all { w -> w.taken_at != null } } } }

    private fun awaitListening(listening: Boolean) = runBlocking {
        withTimeout(10.seconds) { bench.status.first { (it.name == "LISTENING") == listening } }
    }

    @Test
    fun aRequestWithoutTheTokenOrFromAForeignPageIsRefused() {
        connect()
        val ping = request("ping")

        assertEquals(401, open(ping, authorization = null).answer().status)
        assertEquals(401, open(ping, authorization = "Bearer ${"0".repeat(64)}").answer().status)
        assertEquals(403, open(ping, host = "evil.example:${serving.port}").answer().status)
        assertEquals(403, open(ping, headers = listOf("Origin: https://evil.example")).answer().status)
        assertEquals(200, open(ping, host = "localhost:${serving.port}", headers = listOf("Origin: http://localhost:3000")).answer().status)
        assertEquals("", open(ping, authorization = null).answer().body)
        assertEquals(405, open("", method = "GET").answer().status)
        assertEquals(400, open(ping, headers = listOf("MCP-Protocol-Version: 2026-07-28")).answer().status)
    }

    @Test
    fun aBodyOverTheLimitIsRefused() {
        connect()

        assertEquals(413, open(request("ping", "\"${"a".repeat(256 * 1024)}\"")).answer().status)
    }

    @Test
    fun anAgentReadsTheGuideTakesAWishAndPutsTheTile() {
        connect()
        runBlocking { bench.wish("cups", "count my cups") }

        val hello = open(request("initialize", """{"protocolVersion":"2025-06-18","clientInfo":{"name":"claude-code"}}""")).answer()
        assertEquals("2025-06-18", hello.result.getValue("protocolVersion").jsonPrimitive.content)
        assertEquals(202, open("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").answer().status)
        val tools = open(request("tools/list")).answer().result.getValue("tools").jsonArray
        assertEquals(
            listOf("tile_guide", "tile_put", "tile_list", "card_guide", "card_put", "plan_put", "ask", "card_look", "request_kind", "tile_wishes"),
            tools.map { it.jsonObject.getValue("name").jsonPrimitive.content },
        )

        assertTrue("How to make" in call("tile_guide").answer().text)
        assertTrue("## Reference pictures" in call("tile_guide").answer().text)
        assertTrue("tile(" in call("tile_guide", """{"example":"water"}""").answer().text)
        assertTrue("under id cups: count my cups" in call("tile_wishes").answer().text)
        val put = call("tile_put", """{"id":"cups","code":${Json.encodeToString(kotlinx.serialization.serializer<String>(), OLD_DRAWS)}}""").answer()
        assertTrue("Added version 1 of tile cups" in put.text, put.text)
        assertEquals(1, account.value!!.tileVersions("cups").size)
        assertTrue("tile(" in call("tile_list", """{"id":"cups"}""").answer().text)

        val refused = call("tile_put", """{"id":"cups","code":"nonsense("}""").answer()
        assertEquals("true", refused.result.getValue("isError").jsonPrimitive.content)

        val view = Json.encodeToString(kotlinx.serialization.serializer<String>(), OLD_DRAWS)
        val source = "source({ shell: 'cups-today' });"
        call("tile_put", """{"id":"cups","code":$view,"source":"$source"}""").answer()
        val listed = call("tile_list", """{"id":"cups","version":1}""").answer().text
        assertTrue("tile.js:\n$OLD_DRAWS" in listed && "source.js:\n$source" in listed, listed)
        val without = call("tile_put", """{"id":"cups","code":$view}""").answer().text
        assertTrue("source.js" in without && "Not stored" in without, without)
        assertEquals(listOf(source), account.value!!.tileVersions("cups").map { it.second.program?.source })
        assertTrue("source.js:\nsource(" in call("tile_guide", """{"example":"gpu"}""").answer().text)
    }

    @Test
    fun anAgentAtWorkOnATakenBackRequestIsToldToStopAtItsNextCall() {
        connect()
        runBlocking { bench.wish("cups", "count my cups") }
        val session = listOf("Mcp-Session-Id: first")
        call("tile_wishes", headers = session).answer()
        runBlocking { bench.stop("cups") }

        val code = Json.encodeToString(kotlinx.serialization.serializer<String>(), OLD_DRAWS)
        val put = call("tile_put", """{"id":"cups","code":$code}""", session).answer()
        val next = call("tile_wishes", """{"wait":true}""", session).answer().text

        assertTrue("took back the request for cups" in put.text, put.text)
        assertEquals(emptyList(), account.value!!.tileVersions("cups"))
        assertTrue("took back the request for cups" in next, next)
    }

    @Test
    fun aRequestTypedAfterATakenBackOneIsHandedOutAsTheOneToWorkOn() {
        connect()
        runBlocking { bench.wish("cups", "count my cups") }
        val session = listOf("Mcp-Session-Id: first")
        call("tile_wishes", headers = session).answer()
        runBlocking {
            bench.stop("cups")
            time.advanceTimeBy(1.seconds)
            bench.wish("cups", "count my spoons")
        }

        val next = call("tile_wishes", """{"wait":true}""", session).answer().text

        assertTrue("replaced the request for cups" in next, next)
        assertTrue("took back" !in next, next)
        assertTrue("count my spoons" in next, next)
    }

    private fun awaitAway() = runBlocking { withTimeout(10.seconds) { bench.status.first { it == TileAgentStatus.AWAY } } }

    @Test
    fun theListOfTilesNamesTheLayoutsOnTheCardAndTheFreeOnes() {
        connect()
        val programs = mapOf(
            "clock" to "widget(t, { value: 1 })",
            "cups" to "widget(t, { layout: \"poster\" })",
            "drawn" to OLD_DRAWS,
            "mood" to "widget(t, { layout: wet ? \"cut\" : \"split\" })",
        )
        account.update { held -> held!!.copy(tiles = programs.mapValues { TileProgram(name = it.key, code = it.value) }) }

        val listed = call("tile_list").answer().text

        val layouts = "Layouts on the card:\n- clock: side\n- cups: poster\n- drawn: own drawing\n- mood: varies\n" +
            "Free layouts: split, center, cut"
        assertTrue(listed.endsWith(layouts), listed)
    }

    @Test
    fun aClosedAgentIsAwayAtOnceAndItsWishWaitsAgain() {
        connect()
        runBlocking { bench.wish("cups", "count my cups") }
        val session = listOf("Mcp-Session-Id: first")
        val stream = open("", method = "GET", headers = session)
        stream.getInputStream().read()
        call("tile_wishes", headers = session).answer()
        assertTrue(wishes.getValue("cups").taken_at != null)
        assertEquals(TileAgentStatus.WORKING, runBlocking { withTimeout(10.seconds) { bench.status.first { it != TileAgentStatus.AWAY } } })

        stream.close()

        awaitAway()
        assertNull(wishes.getValue("cups").taken_at)
    }

    @Test
    fun aSessionEndedByItsAgentIsAwayAtOnce() {
        connect()
        val session = listOf("Mcp-Session-Id: first")
        call("tile_guide", headers = session).answer()

        assertEquals(200, open("", method = "DELETE", headers = session).answer().status)

        awaitAway()
    }

    @Test
    fun aWaitFitsTheLongestCallOfTheAgentsProgram() {
        val waits = Json.parseToJsonElement("""{"wait":true}""").jsonObject

        assertEquals(50.seconds, wishWait(waits, 50.seconds))
        assertEquals(4.minutes, wishWait(waits, 5000.seconds))
        assertEquals(4.minutes, wishWait(waits, null))
        assertEquals(Duration.ZERO, wishWait(Json.parseToJsonElement("{}").jsonObject, 50.seconds))
    }

    @Test
    fun aHealthCheckIsNotAnAgentThatTakesRequests() {
        connect()

        val hello = open(request("initialize", """{"clientInfo":{"name":"claude-code"}}""")).answer()
        open(request("tools/list")).answer()
        assertNull(account.value!!.tile_agent)
        assertEquals(TileAgentStatus.AWAY, bench.status.value)

        call("tile_guide", headers = listOf("Mcp-Session-Id: ${hello.session}")).answer()
        assertEquals("claude-code", account.value!!.tile_agent?.client)
    }

    private fun put(code: String) =
        call("tile_put", """{"id":"cups","code":${Json.encodeToString(kotlinx.serialization.serializer<String>(), code)}}""").answer()

    @Test
    fun aPutAnswersWithTheTextAndAPictureAndSoDoesTheListOfOneTile() {
        connect()
        val faint = """tile({ sample: {}, render: () => ({ plate: "surface",
            nodes: [text("42", 36, 44, 24, { id: "load", fill: "surface" })] }) });"""

        val answer = put(faint)

        assertTrue("`load` has contrast" in answer.text, answer.text)
        assertEquals("PNG", answer.png!!.copyOfRange(1, 4).decodeToString())
        assertTrue(call("tile_list", """{"id":"cups"}""").answer().png != null)
    }

    @Test
    fun aDrawingThatThrowsStillReturnsTheText() {
        val broken = TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs, painter = { error("no skia") })
        runBlocking { broken.connect() }
        val state = assertIs<TileAgentState.Serving>(broken.state.value)
        val request = request("tools/call", """{"name":"tile_put","arguments":{"id":"cups","code":"tile({ sample: {}, render: () => ({ nodes: [] }) });"}}""")

        val answer = open(request, port = state.port, token = state.token).answer()
        broken.close()

        assertTrue("Added version 1" in answer.text, answer.text)
        assertNull(answer.png)
        assertFalse(state.token in log.all.joinToString())
    }

    @Test
    fun aWaitEndsWhenAWishComes() {
        connect()
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)
        runBlocking { bench.wish("cups", "count my cups") }

        assertTrue("count my cups" in waiting.answer().text)
    }

    @Test
    fun aWishIsNotSwallowedByAClientThatHungUp() {
        connect()
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)
        waiting.close()
        awaitListening(false)
        runBlocking {
            bench.wish("cups", "count my cups")
        }

        assertNull(wishes.getValue("cups").taken_at)
    }

    @Test
    fun aWishTakenForAClientThatJustHungUpGoesBack() {
        val slow = TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs, heartbeat = 1.seconds * 600)
        runBlocking { slow.connect() }
        val state = assertIs<TileAgentState.Serving>(slow.state.value)
        val body = request("tools/call", """{"name":"tile_wishes","arguments":{"wait":true}}""")
        val socket = Socket(InetAddress.getByName("127.0.0.1"), state.port)
        socket.getOutputStream().write(
            (
                "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:${state.port}\r\nAuthorization: Bearer ${state.token}\r\n" +
                    "Content-Length: ${body.length}\r\n\r\n$body"
                ).encodeToByteArray(),
        )
        awaitListening(true)
        socket.close()
        runBlocking { bench.wish("cups", "count my cups") }
        awaitListening(false)
        runBlocking { withTimeout(10.seconds) { account.first { it!!.tile_wishes.getValue("cups").taken_at == null } } }

        slow.close()
    }

    @Test
    fun aCancelledCallStopsWaiting() {
        connect()
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)

        assertEquals(202, open("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":7}}""").answer().status)
        awaitListening(false)
        waiting.close()
    }

    @Test
    fun aRevokeRightAsTheWaitStartsEndsIt() {
        val asked = AtomicBoolean()
        val stopped = CompletableDeferred<Unit>()
        lateinit var early: TileAgentServer
        val inline = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                block.run()
                if (!asked.get() || stopped.isCompleted) return
                val listens = runBlocking { withTimeoutOrNull(1.seconds) { bench.status.first { it.name == "LISTENING" } } } != null
                if (listens && stopped.complete(Unit)) runBlocking { early.revoke() }
            }
        }
        val own = CoroutineScope(SupervisorJob() + inline)
        early = TileAgentServer(own, log, bench, { config.value }, { config.update(it) }, "1.0", runs, heartbeat = 50.milliseconds)
        try {
            runBlocking { early.connect() }
            val at = assertIs<TileAgentState.Serving>(early.state.value)
            val body = request("tools/call", """{"name":"tile_wishes","arguments":{"wait":true}}""")
            asked.set(true)
            open(body, port = at.port, token = at.token).use {
                runBlocking { withTimeout(10.seconds) { stopped.await() } }
                awaitListening(false)
            }
        } finally {
            early.close()
            own.cancel()
        }
    }

    @Test
    fun oneAgentDoesNotCancelTheCallOfAnother() {
        connect()
        val body = request("tools/call", """{"name":"tile_wishes","arguments":{"wait":true}}""")
        val waiting = open(body, headers = listOf("Mcp-Session-Id: first"))
        awaitListening(true)

        val cancel = """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":7}}"""
        assertEquals(202, open(cancel, headers = listOf("Mcp-Session-Id: second")).answer().status)
        runBlocking { bench.wish("cups", "count my cups") }

        assertTrue("count my cups" in waiting.answer().text)
    }

    @Test
    fun aClosedServerDoesNotStartAgain() {
        server.close()

        connect()

        assertEquals(TileAgentState.Off, server.state.value)
    }

    @Test
    fun theUsersOwnProgramIsNamedUntilItIsDisconnected() {
        connect()
        assertNull(serving.client)

        open(request("initialize", """{"clientInfo":{"name":"cursor"}}""")).answer()

        assertEquals("cursor", serving.client)
        assertEquals("cursor", config.value.tile_agent_client)
        runBlocking { server.disconnect() }
        connect()
        assertNull(serving.client)
    }

    @Test
    fun disconnectEndsAWaitAndForgetsTheToken() {
        connect()
        val (port, token) = serving.port to serving.token
        account.update { it!!.copy(tile_agent = TileAgentLink(client = "agent", device = "device".encodeUtf8())) }
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)

        runBlocking { server.disconnect() }

        assertFalse("result" in waiting.answer().body)
        assertEquals("" to 0, config.value.tile_agent_token to config.value.tile_agent_port)
        assertEquals(TileAgentState.Off, server.state.value)
        assertNull(account.value!!.tile_agent)
        connect()
        assertNotEquals(token, serving.token)
        assertTrue(port !in 8790..8799)
    }

    @Test
    fun revokeEndsAWaitAndRefusesTheOldKeyOnTheSamePort() {
        connect()
        val (port, token) = serving.port to serving.token
        open(request("initialize", """{"clientInfo":{"name":"cursor"}}""")).answer()
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)

        runBlocking { server.revoke() }

        assertFalse("result" in waiting.answer().body)
        assertEquals(port to null, serving.port to serving.client)
        assertEquals(serving.token to "", config.value.tile_agent_token to config.value.tile_agent_client)
        assertNull(account.value!!.tile_agent)
        assertEquals(401, open(request("ping"), token = token).answer().status)
        assertEquals(200, open(request("ping")).answer().status)
    }

    @Test
    fun theLineOfAnEarlierRunKeepsWorkingAndATakenPortIsAState() {
        connect()
        val (port, token) = serving.port to serving.token
        val second = TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs)
        runBlocking { second.start() }
        assertEquals(TileAgentState.PortTaken(port), second.state.value)
        server.close()

        runBlocking { second.start() }

        val again = assertIs<TileAgentState.Serving>(second.state.value)
        assertEquals(port to token, again.port to again.token)
        second.close()
    }

    @Test
    fun removingARequestDeletesItsPictures() = runBlocking<Unit> {
        val directory = tempDir("fresence-pictures")
        val store = RequestPictureStore(directory, Dispatchers.IO, log, bench::requestIdsNow)
        val served = TileAgentServer(scope, log, bench, { config.value }, { config.update(it) }, "1.0", runs, pictures = store)
        val at = mint()
        store.keep("cups", at, listOf(RequestPicture(byteArrayOf(1))))
        bench.wish("cups", "count my cups", at)
        assertEquals(1, store.of("cups").size)

        bench.stop("cups")

        await { !directory.resolve("cups").exists() }
        served.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun mint(): Instant {
        time.advanceTimeBy(1)
        val at = TestClock(time).now()
        time.advanceTimeBy(1)
        return at
    }

    private fun keep(request: String, at: Instant, vararg bytes: Byte) = runBlocking {
        pictures.keep(request, at, bytes.map { RequestPicture(byteArrayOf(it)) })
    }

    private fun ask(tile: String, text: String, vararg bytes: Byte) {
        val at = mint()
        keep(tile, at, *bytes)
        runBlocking { bench.wish(tile, text, at) }
    }

    private fun seen(request: String) = runBlocking { pictures.of(request).map { it.bytes.single().toInt() } }

    private fun answeredWith(vararg bytes: Byte) {
        connect()
        ask("cups", "count my cups", *bytes)
        call("tile_wishes").answer()
        put(OLD_DRAWS)
    }

    @Test
    fun aRefusedCorrectionLeavesTheKeptPictures() {
        answeredWith(1)

        keep("cups", mint(), 2)
        runBlocking { bench.wish("cups", "make it blue") }

        assertEquals(listOf(1), seen("cups"))
    }

    @Test
    fun aCorrectionTakenBackLeavesTheKeptPictures() {
        answeredWith(1)
        ask("cups", "make it red", 2)
        assertEquals(listOf(2), seen("cups"))

        runBlocking { bench.stop("cups") }

        assertEquals(listOf(1), seen("cups"))
    }

    @Test
    fun aRestartBetweenKeepingAndAskingShowsTheKeptPictures() = runBlocking<Unit> {
        val directory = tempDir("fresence-pictures")
        fun store() = RequestPictureStore(directory, Dispatchers.IO, log, bench::requestIdsNow)
        connect()
        val at = mint()
        store().keep("cups", at, listOf(RequestPicture(byteArrayOf(1))))
        bench.wish("cups", "count my cups", at)
        call("tile_wishes").answer()
        put(OLD_DRAWS)
        assertEquals(1, store().of("cups").size)

        store().keep("cups", mint(), listOf(RequestPicture(byteArrayOf(2))))

        assertEquals(listOf<Byte>(1), store().of("cups").single().bytes.toList())
    }

    @Test
    fun takingBackARequestWithoutPicturesReturnsNone() {
        answeredWith(1)

        runBlocking { bench.wish("cups", "make it blue") }

        assertTrue(runBlocking { pictures.attached("cups") }.isEmpty())
        assertEquals(listOf(1), seen("cups"))
    }

    @Test
    fun askingAgainBeforeTheAnswerKeepsThePictures() {
        connect()
        ask("cups", "count my cups", 1)
        assertEquals(listOf(1), seen("cups"))

        runBlocking { bench.wish("cups", "count my cups") }

        assertEquals(listOf(1), seen("cups"))
    }

    private fun Answer.shown() = references.map { it.second.single().toInt() }

    @Test
    fun theReferencePicturesOfARequestReachTheAnswerAndACorrectionStillHasThem() {
        connect()
        ask("cups", "count my cups", 1, 2)

        val asked = call("tile_wishes").answer()
        val made = put(OLD_DRAWS)
        runBlocking { bench.wish("cups", "make it red") }
        val corrected = call("tile_wishes").answer()

        assertTrue("under id cups" in asked.text || "tile cups" in asked.text, asked.text)
        assertEquals(listOf(1, 2), asked.shown())
        val label = asked.references.first().first
        assertTrue("request cups" in label && "\"Reference pictures\" in tile_guide" in label, label)
        assertEquals(listOf("text", "image"), made.types)
        assertTrue("make it red" in corrected.text, corrected.text)
        assertEquals(listOf(1, 2), corrected.shown())
    }

    @Test
    fun aRequestWithoutPicturesIsAnsweredAsBefore() {
        connect()
        runBlocking { bench.wish("cups", "count my cups") }

        assertEquals(listOf("text"), call("tile_wishes").answer().types)
        assertEquals(listOf("text", "image"), put(OLD_DRAWS).types)
    }

    @Test
    fun aRunOfTheAppReadsThePicturesAndNamingAChangeTakesThemToTheCard() = runBlocking<Unit> {
        connect()
        val tools = TileAgentTools(bench, log, offscreenPainter, { null }, pictures)
        val over = cardLayout(Json.parseToJsonElement(CLOCK_ROW).jsonObject, "c1", CardMakeup.MIX).layout
        val at = mint()
        keep("r1", at, 3)
        bench.open.ask("r1", "tea", over, "My card", CardMakeup.MIX, at)
        val run = RunPass(bench.take("r1", "first")!!, "secret", scope)
        suspend fun read(tool: String, arguments: String) = tools.call(tool, Json.parseToJsonElement(arguments).jsonObject, "first", run)!!

        val open = read("tile_list", "{}")
        val named = read("request_kind", """{"id":"r1","kind":"change"}""")
        val card = account.value!!.tile_wishes.keys.single()
        val asked = read("tile_list", "{}")

        assertNotEquals("r1", card)
        listOf(open, named, asked).forEach { assertEquals(listOf<Byte>(3), it.pictures.single().webp.toList(), it.text) }
        assertTrue("request $card." in named.pictures.single().label, named.pictures.single().label)
        assertTrue(pictures.of("r1").isEmpty())
    }

    @Test
    fun aRunOfTheAppReadsThePicturesOfAChangeToATileWithItsPicture() = runBlocking<Unit> {
        connect()
        val tools = TileAgentTools(bench, log, offscreenPainter, { null }, pictures)
        bench.wish("cups", "count my cups")
        put(OLD_DRAWS)
        ask("cups", "make it red", 4)
        val run = RunPass(bench.take("cups", "first")!!, "secret", scope)

        val asked = tools.call("tile_list", Json.parseToJsonElement("{}").jsonObject, "first", run)!!

        assertTrue(asked.image != null, asked.text)
        assertEquals(listOf<Byte>(4), asked.pictures.single().webp.toList())
    }

    @Test
    fun theTokenReachesNoLogLine() {
        connect()
        val token = serving.token
        open(request("ping"), authorization = "Bearer ${token}x").answer()
        open("not json").answer()
        call("tile_guide").answer()
        val waiting = call("tile_wishes", """{"wait":true}""")
        awaitListening(true)
        waiting.close()
        awaitListening(false)
        runBlocking { server.disconnect() }

        assertTrue(log.all.isNotEmpty())
        assertTrue(log.all.none { token in it })
    }
}
