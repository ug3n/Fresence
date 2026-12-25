package app.fresence.media

import kotlin.time.Duration

sealed interface ClipPhase {
    data class Playing(val from: Duration) : ClipPhase

    data class Paused(val at: Duration) : ClipPhase

    data class Seeking(val to: Duration, val id: Int, val dragging: Boolean, val reached: Boolean, val resume: Boolean) : ClipPhase

    data class Suspended(val at: Duration, val resume: Boolean) : ClipPhase

    data class Ended(val heldLast: Boolean) : ClipPhase

    data object Failed : ClipPhase
}

sealed interface ClipEvent {
    data class Toggle(val at: Duration) : ClipEvent

    data class SeekBegan(val to: Duration, val id: Int) : ClipEvent

    data class SeekMoved(val to: Duration, val id: Int) : ClipEvent

    data object SeekReleased : ClipEvent

    data class PlayerReached(val id: Int, val at: Duration) : ClipEvent

    data class PlayerEnded(val onLast: Boolean) : ClipEvent

    data object PlayerFailed : ClipEvent

    data class TileClosing(val at: Duration) : ClipEvent

    data object TileReopened : ClipEvent

    data class Restarted(val at: Duration) : ClipEvent

    data object Stepped : ClipEvent
}

fun ClipPhase.on(event: ClipEvent): ClipPhase = when (this) {
    is ClipPhase.Playing -> when (event) {
        is ClipEvent.Toggle -> ClipPhase.Paused(event.at)
        is ClipEvent.SeekBegan -> ClipPhase.Seeking(event.to, event.id, dragging = true, reached = false, resume = true)
        is ClipEvent.PlayerEnded -> ClipPhase.Ended(heldLast = event.onLast)
        is ClipEvent.TileClosing -> ClipPhase.Suspended(event.at, resume = true)
        else -> common(event)
    }
    is ClipPhase.Paused -> when (event) {
        is ClipEvent.Toggle -> ClipPhase.Playing(at)
        is ClipEvent.SeekBegan -> ClipPhase.Seeking(event.to, event.id, dragging = true, reached = false, resume = false)
        is ClipEvent.TileClosing -> ClipPhase.Suspended(event.at, resume = false)
        else -> common(event)
    }
    is ClipPhase.Seeking -> when (event) {
        is ClipEvent.Toggle -> copy(resume = !resume)
        is ClipEvent.SeekBegan -> copy(to = event.to, id = event.id, dragging = true, reached = false)
        is ClipEvent.SeekMoved -> if (dragging) copy(to = event.to, id = event.id, reached = false) else this
        ClipEvent.SeekReleased -> if (reached) settled(to) else copy(dragging = false)
        is ClipEvent.PlayerReached -> when {
            event.id != id -> this
            dragging -> copy(reached = true)
            else -> settled(event.at)
        }
        is ClipEvent.TileClosing -> ClipPhase.Suspended(event.at, resume)
        else -> common(event)
    }
    is ClipPhase.Suspended -> when (event) {
        ClipEvent.TileReopened -> if (resume) ClipPhase.Playing(at) else ClipPhase.Paused(at)
        else -> common(event)
    }
    is ClipPhase.Ended, ClipPhase.Failed -> when (event) {
        is ClipEvent.Restarted -> ClipPhase.Playing(event.at)
        ClipEvent.Stepped -> ClipPhase.Playing(Duration.ZERO)
        else -> this
    }
}

private fun ClipPhase.Seeking.settled(at: Duration): ClipPhase = if (resume) ClipPhase.Playing(at) else ClipPhase.Paused(at)

private fun ClipPhase.common(event: ClipEvent): ClipPhase = when (event) {
    ClipEvent.PlayerFailed -> ClipPhase.Failed
    is ClipEvent.PlayerEnded -> ClipPhase.Ended(heldLast = event.onLast)
    is ClipEvent.Restarted -> ClipPhase.Playing(event.at)
    ClipEvent.Stepped -> ClipPhase.Playing(Duration.ZERO)
    else -> this
}
