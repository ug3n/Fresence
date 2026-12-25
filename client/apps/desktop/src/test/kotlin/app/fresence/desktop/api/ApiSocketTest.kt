package app.fresence.desktop.api

import app.fresence.client.pushed.PushReply
import app.fresence.client.pushed.PushedFailure
import app.fresence.client.pushed.PushedValue
import app.fresence.client.pushed.PushedValueException
import app.fresence.desktop.tempDir
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.SessionState
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fraction
import fresence.content.v1.Scene
import fresence.content.v1.SceneTile
import fresence.content.v1.TextValue
import fresence.content.v1.Value
import fresence.content.v1.Widget
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ClosedByInterruptException
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val OFF = """{"Err":{"code":"off","message":"the local API is off"}}"""

internal class Client(path: Path) : AutoCloseable {
    private val channel = SocketChannel.open(UnixDomainSocketAddress.of(path))
    private val reader: BufferedReader = Channels.newInputStream(channel).bufferedReader()

    fun send(line: String) {
        val bytes = ByteBuffer.wrap("$line\n".toByteArray())
        while (bytes.hasRemaining()) channel.write(bytes)
    }

    // null at the end of the stream
    suspend fun read(): String? = withTimeout(10.seconds) { runInterruptible(Dispatchers.IO) { reader.readLine() } }

    suspend fun ask(line: String): String? {
        send(line)
        return read()
    }

    // A read that times out closes the channel, so it is the last thing a client does.
    suspend fun silentFor(millis: Long): Boolean = try {
        withTimeoutOrNull(millis) { runInterruptible(Dispatchers.IO) { reader.readLine() ?: "end" } } == null
    } catch (_: ClosedByInterruptException) {
        true
    }

    override fun close() = channel.close()
}

internal class Served(val path: Path, val switch: MutableStateFlow<Boolean>, val model: MutableStateFlow<AppModel>, val pushed: FakePushed) {
    lateinit var serving: Job
}

private fun sceneModel(plate: String): AppModel {
    val widget = Widget(id = "w1", scene = SceneTile(ref = ElementRef(element = "tile_cup")))
    return model(theirCard(widget, elements = listOf(drawn(Scene(plate = plate)))))
}

internal fun served(
    pushed: FakePushed = FakePushed(),
    start: AppModel = model(),
    tiles: FakeTiles = FakeTiles(),
    clock: Clock = Now,
    covers: CoverStore? = null,
    pictures: PictureStore? = null,
    test: suspend Served.() -> Unit,
) = runBlocking {
    val path = tempDir("fresence-api").resolve("api.sock")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val served = Served(path, MutableStateFlow(true), MutableStateFlow(start), pushed)
    val requests = ApiRequests(served.model, pushed, tiles, "1.2.3", SilentLog, scope, clock, covers, pictures)
    served.serving = scope.launch {
        serveLocalApi(served.switch, { path }, requests, SilentLog, dropped = { served.model.value.accountDropped() })
    }
    try {
        await { Files.exists(path) && runCatching { Client(path).use { it.ask("""{"version":{}}""") } }.getOrNull() != null }
        served.test()
    } finally {
        served.serving.cancelAndJoin()
        scope.coroutineContext.job.cancelAndJoin()
    }
}

internal suspend fun await(done: suspend () -> Boolean) = withTimeout(10.seconds) {
    while (!done()) delay(10)
}

class ApiSocketTest {
    @Test
    fun anUnknownRequestGetsAnErrorAndTheConnectionStaysOpen() = served {
        Client(path).use { client ->
            assertTrue(client.ask("""{"dance":{}}""")!!.startsWith("""{"Err":{"code":"bad_request""""))
            assertTrue(client.ask("not json")!!.contains("bad_request"))
            assertEquals("""{"Ok":{"version":"1.2.3"}}""", client.ask("""{"version":{}}"""))
        }
    }

    @Test
    fun aRequestLineOver16KiBGetsAnErrorAndTheConnectionCloses() = served {
        Client(path).use { client ->
            assertTrue(client.ask("x".repeat(16 * 1024 + 1))!!.contains("too_long"))
            assertNull(client.read())
        }
    }

    @Test
    fun theSocketIsOnlyForTheOwner() = served {
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)))
    }

    @Test
    fun turningTheSwitchOffSaysSoBeforeItClosesSoItDoesNotReadAsACrash() = served {
        Client(path).use { watching ->
            Client(path).use { idle ->
                assertTrue(watching.ask("""{"watch":{}}""")!!.startsWith("""{"Ok":{"rooms":[{"""))
                idle.ask("""{"version":{}}""")

                switch.value = false

                for (client in listOf(watching, idle)) {
                    assertEquals(OFF, client.read())
                    assertNull(client.read())
                }
            }
        }
        await { !Files.exists(path) }
    }

    @Test
    fun turningTheSwitchOffLeavesNoCoverOnDisk() {
        val dir = tempDir("covers")
        Files.write(dir.resolve("friend.png"), byteArrayOf(1))

        served(covers = CoverStore({ dir }, CoroutineScope(Dispatchers.Default), SilentLog)) {
            switch.value = false

            await { Files.list(dir).use { it.count() } == 0L }
        }
    }

    @Test
    fun getAndWatchWithScenesDrawTheTilesTheAppDrawsItself() {
        val charge = Widget(battery = BatteryTile(devices = listOf(THEIRS.bytes)))
        val element = Element(id = "battery", observed_at = NOW, valid_for = java.time.Duration.ofMinutes(10), battery = Battery(level = 0.5f))

        served(start = model(theirCard(charge, elements = listOf(element)))) {
            Client(path).use { plain ->
                Client(path).use { drawing ->
                    assertFalse(plain.ask("""{"watch":{}}""")!!.contains("\"scene\":{"))
                    assertTrue(drawing.ask("""{"watch":{"scenes":true}}""")!!.contains("\"scene\":{"))
                    Client(path).use { assertTrue(it.ask("""{"get":{"scenes":true}}""")!!.contains("\"scene\":{")) }
                }
            }
        }
    }

    @Test
    fun aClosingAppSaysNothingSoAWidgetKeepsItsTilesDimmed() = served {
        Client(path).use { client ->
            client.ask("""{"watch":{}}""")

            serving.cancelAndJoin()

            assertNull(client.read())
        }
    }

    @Test
    fun aDroppedAccountSaysOffSoItsTilesAreNotKeptDimmed() = served {
        Client(path).use { client ->
            client.ask("""{"version":{}}""")
            model.value = model.value.copy(session = SessionState.Gone(GoneReason.AccountClosed))

            serving.cancelAndJoin()

            assertEquals(OFF, client.read())
            assertNull(client.read())
        }
    }

    @Test
    fun watchSendsTheStateAtOnceThenOnlyChanges() = served {
        Client(path).use { client ->
            client.ask("""{"watch":{}}""")
            model.value = model(roomName = "Pals")

            assertTrue(client.read()!!.contains("Pals"))
            assertTrue(client.silentFor(1500))
        }
    }

    @Test
    fun aSceneChangeReachesOnlyAWatcherThatAskedForScenes() = served(start = sceneModel("primary")) {
        Client(path).use { plain ->
            Client(path).use { drawing ->
                assertFalse(plain.ask("""{"watch":{}}""")!!.contains("\"scene\":{"))
                assertTrue(drawing.ask("""{"watch":{"scenes":true}}""")!!.contains("primary"))
                Client(path).use { assertTrue(it.ask("""{"get":{"scenes":true}}""")!!.contains("primary")) }
                Client(path).use { assertTrue(it.ask("""{"get":{"scenes":1}}""")!!.contains("bad_request")) }

                model.value = sceneModel("tertiary")

                assertTrue(drawing.read()!!.contains("tertiary"))
                assertTrue(plain.silentFor(1500))
            }
        }
    }

    @Test
    fun aClientThatStopsReadingHoldsUpNeitherTheOthersNorGet() = served(start = model(roomName = "a".repeat(1 shl 20))) {
        Client(path).use { stalled ->
            stalled.send("""{"watch":{}}""")
            Client(path).use { watching ->
                watching.ask("""{"watch":{}}""")
                model.value = model(roomName = "b".repeat(1 shl 20))

                assertTrue(watching.read()!!.contains("bbbb"))
                Client(path).use { assertTrue(it.ask("""{"get":{}}""")!!.contains("bbbb")) }

                switch.value = false
                await { !Files.exists(path) }
                switch.value = true
                await { Files.exists(path) }
            }
        }
    }

    @Test
    fun getWithoutAnAccountHasNoRooms() = served(start = AppModel.initial(Config())) {
        Client(path).use { assertEquals("""{"Ok":{"rooms":[]}}""", it.ask("""{"get":{}}""")) }
    }

    @Test
    fun setStoresTheValueAndSaysWhetherACardHasIt() = served {
        pushed.reply = PushReply(onCard = false, hidden = false)
        Client(path).use { client ->
            assertEquals("""{"Ok":{"hidden":false,"on_card":false}}""", client.ask("""{"set":{"name":"build","value":{"text":"passed"}}}"""))
            client.ask("""{"set":{"name":"pulse","value":{"text":"72","fill":0.5},"ttl_s":120}}""")
            client.ask("""{"set":{"name":"pulse","value":{"text":"72"},"ttl_s":0}}""")
        }

        assertEquals(listOf(24.hours, 2.minutes, 0.seconds), pushed.set.map { it.third })
        assertEquals("passed", pushed.set.first().second.text?.text)
    }

    @Test
    fun aValueTheShapeDoesNotAllowNeverReachesTheStore() = served {
        Client(path).use { client ->
            listOf("""{"colour":"red"}""", """{"fill":0.5}""", "\"text\"", "{}").forEach {
                assertTrue(client.ask("""{"set":{"name":"build","value":$it}}""")!!.contains("invalid_value"), it)
            }
            assertTrue(client.ask("""{"set":{"name":"build","value":{"text":"a"},"ttl_s":-1}}""")!!.contains("bad_request"))
        }

        assertTrue(pushed.set.isEmpty())
    }

    @Test
    fun clearAnswersAnEmptyOk() = served {
        Client(path).use { assertEquals("""{"Ok":{}}""", it.ask("""{"clear":{"name":"build"}}""")) }

        assertEquals(listOf("build"), pushed.cleared)
    }

    @Test
    fun valuesListsWhatIsSetAlsoOffTheCard() = served {
        val label = TextValue(text = "71%", subtext = "free")
        pushed.held = listOf(
            PushedValue("disk", Value(fraction = Fraction(fill = 0.5f, label = label)), NOW_KOTLIN, NOW_KOTLIN + 2.hours),
            PushedValue("note", Value(text = TextValue(text = "hi")), NOW_KOTLIN, expiresAt = null),
        )
        Client(path).use { client ->
            assertEquals(
                """{"Ok":{"values":[""" +
                    """{"expires_at":"2026-12-22T20:00:00Z","hidden":false,"name":"disk","on_card":false,""" +
                    """"value":{"fill":0.5,"subtext":"free","text":"71%"}},""" +
                    """{"hidden":false,"name":"note","on_card":false,"value":{"text":"hi"}}]}}""",
                client.ask("""{"values":{}}"""),
            )
            assertTrue(client.ask("""{"values":{"name":"disk"}}""")!!.contains("bad_request"))
        }
    }

    @Test
    fun theStoreRefusalKeepsItsCode() {
        PushedFailure.entries.forEach { failure ->
            served(FakePushed { PushedValueException(failure, "no") }) {
                Client(path).use { assertEquals("""{"Err":{"code":"${failure.code}","message":"no"}}""", it.ask("""{"clear":{"name":"a"}}""")) }
            }
        }
        served(FakePushed { ClientError.Failed("pushed_write_failed") }) {
            Client(path).use { assertTrue(it.ask("""{"clear":{"name":"a"}}""")!!.contains("internal")) }
        }
    }

    @Test
    fun thereIsNoSocketWithoutARuntimeDirectoryOfThisUser() {
        val runtime = tempDir("fresence-runtime")

        assertNull(apiSocketPath("fresence", runtimeDir = null))
        assertNull(apiSocketPath("fresence", runtimeDir = ""))
        assertNull(apiSocketPath("fresence", runtimeDir = runtime.toString(), uid = { -1 }))
        assertFalse(Files.exists(runtime.resolve("fresence")))

        assertEquals(runtime.resolve("fresence/api.sock"), apiSocketPath("fresence", runtimeDir = runtime.toString()))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(runtime.resolve("fresence"))))
    }
}
