package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.StickerId
import app.fresence.ui.model.StickerUi
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.StillCamera
import app.fresence.ui.platform.StillSession
import app.fresence.uikit.frameStepSeconds
import app.fresence.uikit.nextFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

internal val RetakeFor = 3.seconds

internal sealed interface AnswerStage {
    data object Opening : AnswerStage

    data object Framing : AnswerStage

    data object Shooting : AnswerStage

    data class Held(val picture: ImageBitmap) : AnswerStage

    data class Sent(val picture: ImageBitmap) : AnswerStage

    data object Closed : AnswerStage
}

private enum class AnswerPress { SHUTTER, FLIP, RETAKE }

@Stable
internal class ExchangeAnswer(
    val note: StickerId,
    private val camera: StillCamera,
    private val session: StillSession,
    private val files: ShotFiles,
    private val noCamera: () -> Unit = {},
    private val send: suspend (file: String) -> Boolean,
) {
    var stage by mutableStateOf<AnswerStage>(AnswerStage.Opening)
        private set
    var ring by mutableFloatStateOf(0f)
        private set
    val covered: Boolean get() = !session.ready
    val handedOver: Boolean get() = landed && inPane
    val canShoot: Boolean get() = stage == AnswerStage.Framing && session.ready

    // Without a buffer a press is taken only while the flow waits for one, so the second tap of a pair is lost.
    private val presses = Channel<AnswerPress>(Channel.RENDEZVOUS)
    private var answering: Job? = null
    private var file: String? = null
    private var landed by mutableStateOf(false)
    private var inPane by mutableStateOf(false)

    fun start(scope: CoroutineScope) {
        if (answering != null) return
        answering = scope.launch {
            var sent = false
            try {
                sent = answer()
            } finally {
                withContext(NonCancellable) { dropFile() }
                if (!sent) stage = AnswerStage.Closed
            }
        }
    }

    fun shoot() {
        if (canShoot) presses.trySend(AnswerPress.SHUTTER)
    }

    fun flip() {
        if (canShoot) presses.trySend(AnswerPress.FLIP)
    }

    fun retake() {
        if (stage is AnswerStage.Held) presses.trySend(AnswerPress.RETAKE)
    }

    fun notNow() {
        if (stage !is AnswerStage.Sent) leave()
    }

    fun landed() {
        landed = true
        closeOnceShown()
    }

    fun follow(shown: StickerUi?) {
        val exchange = shown?.exchange ?: return leave()
        val answered = exchange.answered || exchange.friend != null
        if (stage !is AnswerStage.Sent) {
            if (answered) leave()
            return
        }
        inPane = exchange.friend != null
        closeOnceShown()
    }

    private fun closeOnceShown() {
        if (stage is AnswerStage.Sent && handedOver) stage = AnswerStage.Closed
    }

    private fun leave() {
        answering?.cancel()
        stage = AnswerStage.Closed
    }

    private suspend fun answer(): Boolean {
        if (!opened()) {
            noCamera()
            return false
        }
        while (true) {
            val picture = framed()
            stage = AnswerStage.Held(picture)
            if (retaken()) {
                dropFile()
                continue
            }
            stage = AnswerStage.Sent(picture)
            return sent()
        }
    }

    private suspend fun opened(): Boolean = (camera.permitted || camera.requestPermission()) && session.use(camera.camera)

    private suspend fun framed(): ImageBitmap {
        while (true) {
            stage = AnswerStage.Framing
            when (presses.receive()) {
                AnswerPress.SHUTTER -> shot()?.let { return it }
                AnswerPress.FLIP -> turnAround()
                AnswerPress.RETAKE -> Unit
            }
        }
    }

    private suspend fun turnAround() {
        val before = camera.camera
        val other = if (before == ClipCamera.FRONT) ClipCamera.BACK else ClipCamera.FRONT
        if (session.use(other)) camera.camera = other
    }

    private suspend fun shot(): ImageBitmap? {
        stage = AnswerStage.Shooting
        withContext(NonCancellable) { file = session.shoot()?.file }
        val picture = file?.let { files.picture(it) }
        if (picture == null) dropFile()
        return picture
    }

    private suspend fun retaken(): Boolean = coroutineScope {
        val retake = async { presses.receive() }
        val expiry = async { countDown() }
        select {
            retake.onAwait { true }
            expiry.onAwait { false }
        }.also { coroutineContext.cancelChildren() }
    }

    // Counts drawn frames only: the clock of a hidden app gives none, so a shot is not sent behind the user's back.
    private suspend fun countDown() {
        ring = 0f
        val whole = RetakeFor.toDouble(DurationUnit.SECONDS).toFloat()
        var last = nextFrame { it }
        while (ring < 1f) {
            val now = nextFrame { it }
            ring = (ring + frameStepSeconds(last, now) / whole).coerceAtMost(1f)
            last = now
        }
    }

    private suspend fun sent(): Boolean = withContext(NonCancellable) { file?.let { send(it) } ?: false }

    private suspend fun dropFile() {
        val left = file ?: return
        file = null
        files.delete(left)
    }
}
