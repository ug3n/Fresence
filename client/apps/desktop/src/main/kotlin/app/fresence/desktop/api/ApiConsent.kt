package app.fresence.desktop.api

import app.fresence.desktop.start.StartStage
import app.fresence.model.AppModel
import app.fresence.model.SessionState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import kotlin.concurrent.thread

// Keep in agreement with cli/fresence/consent.go.
internal const val API_CONSENT_REQUEST = "ALLOW_API"

private const val DISCARDED_BYTES = 64

private enum class ConsentReply { ASKING, ALLOWED, REFUSED }

private enum class ConsentStep { Wait, NeedsAccount, Ask, Granted }

private fun AppModel.consentStep(): ConsentStep = when {
    config.local_api -> ConsentStep.Granted
    session == SessionState.Starting -> ConsentStep.Wait
    me == null || accountDropped() -> ConsentStep.NeedsAccount
    else -> ConsentStep.Ask
}

internal class ApiConsent {
    private val waitingCommands = MutableStateFlow<Set<SocketChannel>>(emptySet())
    val waiting: Flow<Int> = waitingCommands.map { it.size }
    private val question = MutableStateFlow(false)
    val asking: StateFlow<Boolean> = question.asStateFlow()

    fun take(command: SocketChannel) {
        thread(isDaemon = true, name = "api-consent") {
            command.use {
                try {
                    synchronized(command) {
                        waitingCommands.update { it + command }
                        command.say(ConsentReply.ASKING)
                    }
                    command.awaitEnd()
                } catch (_: IOException) {
                    return@use
                } finally {
                    waitingCommands.update { it - command }
                }
            }
        }
    }

    fun refuse() = answer(ConsentReply.REFUSED)

    suspend fun follow(stages: Flow<StartStage>, models: Flow<AppModel>, openApp: () -> Unit) {
        waiting.map { it > 0 }.distinctUntilChanged().collectLatest { wanted ->
            question.value = false
            if (!wanted) return@collectLatest
            if (stages.first { it != StartStage.Quiet } != StartStage.Open) openApp()
            models.map { it.consentStep() }.distinctUntilChanged().collect { step ->
                question.value = step == ConsentStep.Ask
                if (step == ConsentStep.NeedsAccount) openApp()
                if (step == ConsentStep.Granted) answer(ConsentReply.ALLOWED)
            }
        }
    }

    private fun answer(reply: ConsentReply) = waitingCommands.getAndUpdate { emptySet() }.forEach { command ->
        try {
            synchronized(command) { command.use { it.say(reply) } }
        } catch (_: IOException) {
            return@forEach
        }
    }
}

private fun SocketChannel.say(reply: ConsentReply) {
    write(ByteBuffer.wrap("${reply.name.lowercase()}\n".toByteArray()))
}

private fun SocketChannel.awaitEnd() {
    val discarded = ByteBuffer.allocate(DISCARDED_BYTES)
    while (read(discarded) >= 0) discarded.clear()
}
