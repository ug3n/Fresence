package app.fresence.desktop.api

import app.fresence.desktop.Launch
import app.fresence.desktop.LaunchRequest
import app.fresence.desktop.SingleInstance
import app.fresence.desktop.start.StartStage
import app.fresence.desktop.tempDir
import app.fresence.model.AppModel
import app.fresence.model.SessionState
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

private val PATIENCE = 5.seconds

private class WaitingCommand(socket: Path) : AutoCloseable {
    private val channel = SocketChannel.open(UnixDomainSocketAddress.of(socket))
    private val replies = Channels.newInputStream(channel).bufferedReader()

    init {
        channel.write(ByteBuffer.wrap("ALLOW_API\n".toByteArray()))
        assertEquals("asking", reply())
    }

    fun reply(): String? = replies.readLine()

    override fun close() = channel.close()
}

class ApiConsentTest {
    private val dir = tempDir("fresence-consent")
    private val socket = dir.resolve("desktop.sock")
    private val withAccount = model().copy(session = SessionState.Online)
    private val models = MutableStateFlow(withAccount)
    private val stage = MutableStateFlow<StartStage>(StartStage.Open)
    private val launches = LinkedBlockingQueue<Launch>()
    private val appOpened = LinkedBlockingQueue<Unit>()
    private val consent = ApiConsent()
    private val instance = checkNotNull(
        SingleInstance.claim(
            Files.createTempFile(dir, "lock", null),
            socket,
            Launch(LaunchRequest.OPEN),
            onConsentRequest = consent::take,
        ) { launches.put(it) },
    )
    private val scope = CoroutineScope(Dispatchers.Default).apply {
        launch { consent.follow(stage, models) { appOpened.put(Unit) } }
    }

    @AfterTest
    fun stop() {
        scope.cancel()
        instance.close()
    }

    private fun awaitAsking(asked: Boolean) = runBlocking { withTimeout(PATIENCE) { consent.asking.first { it == asked } } }

    private fun awaitWaiting(commands: Int) = runBlocking { withTimeout(PATIENCE) { consent.waiting.first { it == commands } } }

    private fun allow() = models.update { it.copy(config = it.config.copy(local_api = true)) }

    @Test
    fun aWaitingCommandGoesOnOnceTheApiIsTurnedOn() {
        WaitingCommand(socket).use { command ->
            awaitAsking(true)
            allow()

            assertEquals("allowed", command.reply())
            assertNull(command.reply())
        }
        awaitAsking(false)
    }

    @Test
    fun oneRefusalAnswersEveryWaitingCommand() {
        WaitingCommand(socket).use { watch ->
            WaitingCommand(socket).use { get ->
                awaitAsking(true)
                consent.refuse()

                assertEquals(listOf<String?>("refused", "refused"), listOf(watch.reply(), get.reply()))
            }
        }
        awaitAsking(false)
    }

    @Test
    fun theQuestionLeavesWithTheLastCommand() {
        val watch = WaitingCommand(socket)
        val get = WaitingCommand(socket)
        awaitAsking(true)
        watch.close()
        awaitWaiting(1)
        assertEquals(true, consent.asking.value)

        get.close()

        awaitAsking(false)
    }

    @Test
    fun aRefusedCommandCanAskAgain() {
        WaitingCommand(socket).use {
            awaitAsking(true)
            consent.refuse()
            assertEquals("refused", it.reply())
        }
        awaitAsking(false)
        WaitingCommand(socket).use { awaitAsking(true) }
    }

    @Test
    fun aWaitingCommandDoesNotHoldTheNextLaunch() {
        WaitingCommand(socket).use {
            awaitAsking(true)

            SingleInstance.forward(socket, Launch(LaunchRequest.EDIT_CARD))

            assertEquals(Launch(LaunchRequest.EDIT_CARD), launches.poll(PATIENCE.inWholeSeconds, TimeUnit.SECONDS))
        }
    }

    @Test
    fun withoutAnAccountTheAppOpensAndAsksOnceThereIsOne() {
        models.value = AppModel.initial(Config()).copy(session = SessionState.NoAccount)
        WaitingCommand(socket).use {
            assertEquals(Unit, appOpened.poll(PATIENCE.inWholeSeconds, TimeUnit.SECONDS))
            assertFalse(consent.asking.value)

            models.value = withAccount

            awaitAsking(true)
        }
    }

    @Test
    fun aLockedKeyringOpensTheAppAndAnApiAlreadyOnNeedsNoQuestion() {
        stage.value = StartStage.Waiting(null)
        allow()
        WaitingCommand(socket).use { command ->
            assertEquals(Unit, appOpened.poll(PATIENCE.inWholeSeconds, TimeUnit.SECONDS))
            assertEquals("allowed", command.reply())
        }
    }
}
