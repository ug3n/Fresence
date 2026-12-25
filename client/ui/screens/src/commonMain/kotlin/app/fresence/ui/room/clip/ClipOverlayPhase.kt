package app.fresence.ui.room.clip

import app.fresence.ui.clip.ClipCut

sealed interface ClipOverlayPhase {
    data object Ready : ClipOverlayPhase

    data object Docked : ClipOverlayPhase

    data class Reviewing(val trimming: Boolean) : ClipOverlayPhase
}

sealed interface ClipOverlayEvent {
    data class Shown(val stage: ClipStage) : ClipOverlayEvent

    data object Locked : ClipOverlayEvent

    data object EditToggled : ClipOverlayEvent

    data object EditClosed : ClipOverlayEvent
}

fun ClipOverlayPhase.on(event: ClipOverlayEvent): ClipOverlayPhase = when (event) {
    is ClipOverlayEvent.Shown -> when (event.stage) {
        ClipStage.HOLDING -> ClipOverlayPhase.Docked
        ClipStage.REVIEWING -> this as? ClipOverlayPhase.Reviewing ?: ClipOverlayPhase.Reviewing(trimming = false)
        else -> this
    }
    ClipOverlayEvent.Locked -> if (this is ClipOverlayPhase.Reviewing) ClipOverlayPhase.Ready else this
    ClipOverlayEvent.EditToggled -> if (this is ClipOverlayPhase.Reviewing) copy(trimming = !trimming) else this
    ClipOverlayEvent.EditClosed -> if (this is ClipOverlayPhase.Reviewing) copy(trimming = false) else this
}

val ClipOverlayPhase.trimming: Boolean get() = this is ClipOverlayPhase.Reviewing && trimming

val ClipOverlayPhase.docked: Boolean get() = this == ClipOverlayPhase.Docked

data class FinishedClip(val file: String, val cut: ClipCut?)

sealed interface ClipSendPhase {
    val kept: FinishedClip?

    data object Idle : ClipSendPhase {
        override val kept: FinishedClip? = null
    }

    data class Flying(override val kept: FinishedClip?) : ClipSendPhase

    data class Unsent(val finished: FinishedClip) : ClipSendPhase {
        override val kept: FinishedClip get() = finished
    }
}

sealed interface ClipSendEvent {
    data object Departed : ClipSendEvent

    data class Refused(val finished: FinishedClip?) : ClipSendEvent
}

fun ClipSendPhase.on(event: ClipSendEvent): ClipSendPhase = when (event) {
    ClipSendEvent.Departed -> ClipSendPhase.Flying(kept)
    is ClipSendEvent.Refused -> (event.finished ?: kept)?.let { ClipSendPhase.Unsent(it) } ?: ClipSendPhase.Idle
}

val ClipSendPhase.flying: Boolean get() = this is ClipSendPhase.Flying
