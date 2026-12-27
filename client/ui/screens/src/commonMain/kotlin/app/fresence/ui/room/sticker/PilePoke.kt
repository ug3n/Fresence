package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.GraphicsLayerScope
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val KICK_AMP = 0.06f
private const val WOBBLE_CAP = 0.14f
private const val SQUEEZE_AFTER_MS = 180
internal const val SQUEEZE = 0.92f

@Stable
internal class PilePoke(private val scope: CoroutineScope, private val haptics: () -> Haptics?) {
    private var poked by mutableStateOf<PileNote?>(null)
    val busy: Boolean get() = poked?.let { it.squash.isRunning || it.squeeze.isRunning } == true

    fun start(touch: PileTouch, note: PileNote, held: () -> Boolean) {
        poked = note
        kick(note)
        haptics()?.play(Haptic.STICKER_POKE)
        touch.hold = scope.launchAfter(SQUEEZE_AFTER_MS) {
            if (!held()) return@launchAfter
            touch.squeezed = true
            haptics()?.play(Haptic.STICKER_SQUEEZE)
            scope.launch { note.squeeze.animateTo(SQUEEZE, Motion.pokeSqueeze) }
        }
    }

    fun end(touch: PileTouch, note: PileNote?) {
        touch.hold?.cancel()
        touch.hold = null
        if (!touch.squeezed) return
        touch.squeezed = false
        if (note == null) return
        haptics()?.play(Haptic.STICKER_SQUEEZE_RELEASE)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.squeeze.animateTo(1f, Motion.pokeRelease) }
    }

    private fun kick(note: PileNote) {
        val swing = note.squash.velocity / Motion.PokeOmega
        val amp = min(hypot(note.squash.value, swing) + KICK_AMP, WOBBLE_CAP)
        val speed = Motion.PokeOmega * sqrt(max(amp * amp - note.squash.value * note.squash.value, 0f))
        scope.launch(start = CoroutineStart.UNDISPATCHED) { note.squash.animateTo(0f, Motion.pokeWobble, speed) }
    }
}

internal fun GraphicsLayerScope.squash(note: PileNote) {
    scaleX = (1f + note.squash.value) * note.squeeze.value
    scaleY = (1f - note.squash.value) * note.squeeze.value
}
