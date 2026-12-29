package app.fresence.devreport

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun tunnelled(relay: ServerSocket) = OkHttpClient.Builder()
    .proxy(java.net.Proxy.NO_PROXY)
    .socketFactory(ConnectTunnel(InetSocketAddress(InetAddress.getLoopbackAddress(), relay.localPort)))
    .build()

private fun bundle(id: String, wallMs: Long, extra: Map<ReportPart, ByteArray> = emptyMap()) = ReportBundle(
    id,
    wallMs,
    mapOf(
        ReportPart.REPORT to """{"id":"$id"}""".toByteArray(),
        ReportPart.EVENTS to "".toByteArray(),
        ReportPart.LOG to "log $id".toByteArray(),
    ) + extra,
)

class ReportOutboxTest {
    private val dir: File = Files.createTempDirectory("outbox").toFile()
    private val servers = mutableListOf<HttpServer>()

    @AfterTest
    fun cleanUp() {
        servers.forEach { it.stop(0) }
        dir.deleteRecursively()
    }

    private class Board(var answer: (String) -> Delivery) : ReportPost {
        val posted = mutableListOf<String>()
        val bodies = mutableMapOf<String, Set<ReportPart>>()

        override suspend fun post(id: String, parts: Map<ReportPart, File>): Delivery {
            posted += id
            val delivery = answer(id)
            if (delivery == Delivery.Delivered) bodies[id] = parts.keys
            return delivery
        }
    }

    @Test
    fun `an unreachable board keeps the report and the next one arrives after it`() = runBlocking {
        val board = Board { Delivery.Waiting }
        val outbox = ReportOutbox(dir, board)
        assertEquals(Delivery.Waiting, outbox.submit(bundle("first", 1_000)))
        assertEquals(Delivery.Waiting, outbox.submit(bundle("second", 2_000)))
        board.posted.clear()
        board.answer = { Delivery.Delivered }
        assertEquals(Delivery.Delivered, outbox.submit(bundle("third", 3_000)))
        assertEquals(listOf("first", "second", "third"), board.posted)
    }

    @Test
    fun `a delivered report leaves the outbox`() = runBlocking {
        val board = Board { Delivery.Delivered }
        val outbox = ReportOutbox(dir, board)
        outbox.submit(bundle("only", 1_000))
        board.posted.clear()
        outbox.submit(bundle("next", 2_000))
        assertEquals(listOf("next"), board.posted)
    }

    @Test
    fun `retrying the same report sends it once more but stores it once`() = runBlocking {
        val board = Board { Delivery.Waiting }
        val outbox = ReportOutbox(dir, board)
        outbox.submit(bundle("same", 1_000))
        outbox.submit(bundle("same", 1_000))
        assertEquals(1, dir.listFiles()!!.count { it.isDirectory })
        board.answer = { Delivery.Delivered }
        board.posted.clear()
        assertEquals(Delivery.Delivered, outbox.submit(bundle("same", 1_000)))
        assertEquals(listOf("same"), board.posted)
    }

    @Test
    fun `a waiting report is sent before a newer one even when ids sort the other way`() = runBlocking {
        val board = Board { Delivery.Waiting }
        val outbox = ReportOutbox(dir, board)
        outbox.submit(bundle("zzzz", 1_000))
        board.answer = { Delivery.Delivered }
        board.posted.clear()
        outbox.submit(bundle("aaaa", 2_000))
        assertEquals(listOf("zzzz", "aaaa"), board.posted)
    }

    @Test
    fun `a rejected report does not block the ones behind it`() = runBlocking {
        val board = Board { id -> if (id == "bad") Delivery.Rejected(400) else Delivery.Delivered }
        val outbox = ReportOutbox(dir, board)
        val bad = outbox.submit(bundle("bad", 1_000))
        assertEquals(Delivery.Rejected(400), bad)
        board.posted.clear()
        assertEquals(Delivery.Delivered, outbox.submit(bundle("good", 2_000)))
        assertEquals(listOf("good"), board.posted)
        assertTrue(File(dir, "rejected").listFiles()!!.single().name.endsWith("_bad"))
    }

    @Test
    fun `optional parts are posted only when present`() = runBlocking {
        val board = Board { Delivery.Delivered }
        val outbox = ReportOutbox(dir, board)
        outbox.submit(bundle("plain", 1_000))
        val full = mapOf(
            ReportPart.SCREENSHOT to byteArrayOf(1),
            ReportPart.SCREEN to "{}".toByteArray(),
            ReportPart.VIDEO to byteArrayOf(2),
        )
        outbox.submit(bundle("full", 2_000, full))
        assertEquals(setOf(ReportPart.REPORT, ReportPart.EVENTS, ReportPart.LOG), board.bodies["plain"])
        assertEquals(ReportPart.entries.toSet(), board.bodies["full"])
    }

    @Test
    fun `a bundle without a required part is refused`() {
        val failure = runCatching { ReportBundle("x", 1, mapOf(ReportPart.REPORT to ByteArray(0))) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    private class Received(val token: String?, val contentType: String, val body: ByteArray)

    private fun board(status: Int = 200, received: MutableList<Received> = CopyOnWriteArrayList()): Pair<String, MutableList<Received>> {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/_report") { exchange ->
            val headers = exchange.requestHeaders
            received += Received(headers.getFirst("X-Report-Token"), headers.getFirst("Content-Type"), exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}/_report" to received
    }

    @Test
    fun `the post is multipart with the token and the contract part names`() = runBlocking {
        val (url, received) = board()
        val outbox = ReportOutbox(dir, HttpReportPost(OkHttpClient(), url, "secret"))
        val result = outbox.submit(bundle("20261114-101502-k7qx", 1_000, mapOf(ReportPart.SCREENSHOT to byteArrayOf(9, 8, 7))))
        assertEquals(Delivery.Delivered, result)
        val request = received.single()
        assertEquals("secret", request.token)
        assertTrue(request.contentType.startsWith("multipart/form-data"))
        val text = String(request.body, Charsets.ISO_8859_1)
        for (field in listOf("report", "events", "log", "screenshot")) assertTrue(text.contains("name=\"$field\""), field)
        assertTrue(text.contains("filename=\"screenshot.jpg\""))
        assertFalse(text.contains("name=\"video\""))
    }

    @Test
    fun `a 401 is rejected and a 500 or a dead port waits`() = runBlocking {
        val (refused, _) = board(status = 401)
        assertEquals(Delivery.Rejected(401), ReportOutbox(File(dir, "a"), HttpReportPost(OkHttpClient(), refused, "wrong")).submit(bundle("a", 1)))
        val (broken, _) = board(status = 500)
        assertEquals(Delivery.Waiting, ReportOutbox(File(dir, "b"), HttpReportPost(OkHttpClient(), broken, "t")).submit(bundle("b", 1)))
        val dead = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { "http://127.0.0.1:${it.localPort}/_report" }
        assertEquals(Delivery.Waiting, ReportOutbox(File(dir, "c"), HttpReportPost(OkHttpClient(), dead, "t")).submit(bundle("c", 1)))
    }

    @Test
    fun `a report is not left unsent when the first route to the board is gone`() = runBlocking {
        val (url, received) = board()
        val dead = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { "http://127.0.0.1:${it.localPort}/_report" }
        val routes = FirstReachable(listOf(dead, url).map { HttpReportPost(OkHttpClient(), it, "t") })
        assertEquals(Delivery.Delivered, ReportOutbox(dir, routes).submit(bundle("second", 1)))
        assertEquals(1, received.size)
    }

    @Test
    fun `the tunnel asks the relay for CONNECT to the board and then speaks plain http through it`() = runBlocking {
        val (url, received) = board()
        val boardPort = url.substringAfterLast(':').substringBefore('/').toInt()
        val connects = CopyOnWriteArrayList<String>()
        val relay = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            relay.accept().use { client ->
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(client.getInputStream().read().toChar())
                connects += head.lineSequence().first()
                val upstream = java.net.Socket(InetAddress.getLoopbackAddress(), boardPort)
                client.getOutputStream().write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                val back = thread(isDaemon = true) { upstream.getInputStream().copyTo(client.getOutputStream()) }
                client.getInputStream().copyTo(upstream.getOutputStream())
                back.join(1_000)
                upstream.close()
            }
        }
        val http = tunnelled(relay)
        val result = ReportOutbox(dir, HttpReportPost(http, url, "t")).submit(bundle("tunnelled", 1))
        relay.close()
        assertEquals(Delivery.Delivered, result)
        assertEquals(listOf("CONNECT 127.0.0.1:$boardPort HTTP/1.1"), connects)
        assertEquals(1, received.size)
    }

    @Test
    fun `a relay that refuses the target is an unreachable board`() = runBlocking {
        val relay = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            relay.accept().use { client ->
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(client.getInputStream().read().toChar())
                client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
            }
        }
        val http = tunnelled(relay)
        assertEquals(Delivery.Waiting, ReportOutbox(dir, HttpReportPost(http, "http://127.0.0.1:1/_report", "t")).submit(bundle("refused", 1)))
        relay.close()
    }
}

class ReportJsonTest {
    private val device = DeviceInfo("Pixel 6 Pro", 35, 120, NavMode.GESTURE, 1440, 3120)
    private val info = ReportInfo(
        id = "20261114-101502-k7qx",
        createdAt = OffsetDateTime.of(2026, 11, 14, 10, 15, 2, 987_000_000, ZoneOffset.ofHours(3)),
        kind = "bug",
        text = "scroll jumps",
        buildId = "20261114-0930-638535eb8",
        appVersion = "0.1.0-dev",
        device = device,
        route = "room",
        data = DataKind.DEMO,
        devServer = DevServer.UP,
        wallMs = 1_763_104_502_000,
        monoNs = 81_234_567_890_123,
    )

    @Test
    fun `report json carries the contract fields`() {
        val json = Json.parseToJsonElement(reportJson(info)).jsonObject
        assertEquals("20261114-101502-k7qx", json["id"]!!.jsonPrimitive.content)
        assertEquals("2026-11-14T10:15:02+03:00", json["created_at"]!!.jsonPrimitive.content)
        assertEquals("bug", json["kind"]!!.jsonPrimitive.content)
        assertEquals("scroll jumps", json["text"]!!.jsonPrimitive.content)
        assertEquals("20261114-0930-638535eb8", json["build_id"]!!.jsonPrimitive.content)
        assertEquals("0.1.0-dev", json["app_version"]!!.jsonPrimitive.content)
        val device = json["device"]!!.jsonObject
        assertEquals("Pixel 6 Pro", device["model"]!!.jsonPrimitive.content)
        assertEquals(35, device["sdk"]!!.jsonPrimitive.int)
        assertEquals(120, device["refresh_hz"]!!.jsonPrimitive.int)
        assertEquals("gesture", device["nav_mode"]!!.jsonPrimitive.content)
        assertEquals(listOf(1440, 3120), device["screen_px"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals("room", json["route"]!!.jsonPrimitive.content)
        assertEquals("demo", json["data"]!!.jsonPrimitive.content)
        assertEquals("up", json["dev_server"]!!.jsonPrimitive.content)
        assertEquals(1_763_104_502_000, json["clock"]!!.jsonObject["wall_ms"]!!.jsonPrimitive.long)
        assertEquals(81_234_567_890_123, json["clock"]!!.jsonObject["mono_ns"]!!.jsonPrimitive.long)
    }

    @Test
    fun `navigation modes and server states use the wire words`() {
        assertEquals(listOf("gesture", "three_button", "two_button"), NavMode.entries.map { it.wire })
        assertEquals(listOf("up", "down", "unknown"), DevServer.entries.map { it.wire })
        assertEquals(listOf("demo", "real"), DataKind.entries.map { it.wire })
    }

    @Test
    fun `an unknown route is null`() {
        val unknown = ReportInfo(info.id, info.createdAt, "idea", "x", "b", "v", device, null, DataKind.REAL, DevServer.UNKNOWN, 1, 2)
        val json = Json.parseToJsonElement(reportJson(unknown)).jsonObject
        assertEquals(JsonNull, json["route"])
    }

    @Test
    fun `an id is the send time and 4 characters without 0 O 1 and I`() {
        val at = OffsetDateTime.of(2026, 11, 14, 10, 15, 2, 0, ZoneOffset.ofHours(3))
        val ids = (0 until 200).map { reportId(at, Random(it)) }
        assertTrue(ids.all { Regex("20261114-101502-[a-z2-9]{4}").matches(it) })
        assertTrue(ids.none { id -> id.substringAfterLast('-').any { it in "01oil" } })
        assertTrue(ids.toSet().size > 150)
    }
}
