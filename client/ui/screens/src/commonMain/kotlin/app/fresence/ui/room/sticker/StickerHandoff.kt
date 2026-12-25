package app.fresence.ui.room.sticker

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

enum class StickerStage { PAD, EDITOR }

internal enum class SheetAt { PAD, TO_EDITOR, PAPER, TO_PAD }

@Stable
class StickerHandoff internal constructor(stage: StickerStage) {
    internal val fromPad: Boolean = stage == StickerStage.PAD
    internal val rise = Animatable(if (fromPad) 0f else 1f)
    internal val scrimShare = Animatable(0f)

    var stage by mutableStateOf(stage)
        private set
    internal var sheet by mutableStateOf(if (fromPad) SheetAt.PAD else SheetAt.PAPER)
    val torn by derivedStateOf { sheet == SheetAt.TO_EDITOR }
    internal val shelving by derivedStateOf { sheet == SheetAt.TO_PAD }
    internal val covered by derivedStateOf { fromPad && sheet == SheetAt.PAPER }
    internal var slot by mutableStateOf<Rect?>(null)
        private set
    internal var slotLift: () -> Float = { 0f }
        private set
    internal var padReveal by mutableStateOf<(() -> Float)?>(null)
        private set
    internal var editorClosing by mutableStateOf(false)
        private set
    internal var pad: StickerPad? = null
        private set

    internal fun attachPad(pad: StickerPad) {
        this.pad = pad
    }

    internal fun detachPad(pad: StickerPad) {
        if (this.pad === pad) this.pad = null
    }

    internal suspend fun takeFlight() {
        slot = null
        scrimShare.snapTo(0f)
        sheet = SheetAt.TO_EDITOR
        stage = StickerStage.EDITOR
    }

    internal fun landed() {
        sheet = SheetAt.PAPER
    }

    internal fun shelve() {
        sheet = SheetAt.TO_PAD
    }

    internal fun onPad() {
        sheet = SheetAt.PAD
    }

    internal fun reportSlot(rest: Rect) {
        slot = rest
    }

    internal fun reportLift(lift: () -> Float) {
        slotLift = lift
    }

    internal fun reportReveal(reveal: (() -> Float)?) {
        padReveal = reveal
    }

    internal fun closingEditor(closing: Boolean) {
        editorClosing = closing
    }

    internal fun backToPad() {
        stage = StickerStage.PAD
    }
}
