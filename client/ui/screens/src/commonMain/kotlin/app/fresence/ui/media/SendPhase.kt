package app.fresence.ui.media

import androidx.compose.runtime.Immutable
import app.fresence.model.MediaKind

@Immutable
sealed interface SendPhase {
    data object Idle : SendPhase

    data class Preparing(val kind: MediaKind) : SendPhase

    data class Open(val media: PendingMedia) : SendPhase

    data class Submitting(val media: PendingMedia?) : SendPhase

    data class Closing(private val sent: PostUiState, val media: PendingMedia) : SendPhase {
        fun over(live: PostUiState) = sent.copy(flow = live.flow)
    }

    data class Dismissed(private val sent: PostUiState, val media: PendingMedia) : SendPhase {
        fun over(live: PostUiState) = sent.copy(flow = live.flow)
    }
}

sealed interface SendEvent : FlowEvent {
    data class Expected(val kind: MediaKind) : SendEvent

    data class Picked(val media: PendingMedia) : SendEvent

    data object Abandoned : SendEvent

    data object Cleared : SendEvent

    data class Dismissed(val shown: PostUiState) : SendEvent

    data object Submitted : SendEvent

    data class Sent(val shown: PostUiState) : SendEvent

    data object Failed : SendEvent

    data object Closed : SendEvent
}

fun SendPhase.on(event: SendEvent): SendPhase = when (this) {
    SendPhase.Idle -> raisedBy(event) ?: if (event == SendEvent.Submitted) SendPhase.Submitting(null) else this
    is SendPhase.Preparing -> raisedBy(event) ?: if (event == SendEvent.Abandoned || event == SendEvent.Cleared) SendPhase.Idle else this
    is SendPhase.Open -> raisedBy(event) ?: openOn(event)
    is SendPhase.Submitting -> submittingOn(event)
    is SendPhase.Closing, is SendPhase.Dismissed -> raisedBy(event) ?: if (event == SendEvent.Closed) SendPhase.Idle else this
}

private fun raisedBy(event: SendEvent): SendPhase? = when (event) {
    is SendEvent.Expected -> SendPhase.Preparing(event.kind)
    is SendEvent.Picked -> SendPhase.Open(event.media)
    SendEvent.Abandoned, SendEvent.Cleared, is SendEvent.Dismissed, SendEvent.Submitted, is SendEvent.Sent, SendEvent.Failed, SendEvent.Closed -> null
}

private fun SendPhase.Open.openOn(event: SendEvent): SendPhase = when (event) {
    SendEvent.Cleared -> SendPhase.Idle
    is SendEvent.Dismissed -> SendPhase.Dismissed(event.shown, media)
    SendEvent.Submitted -> SendPhase.Submitting(media)
    is SendEvent.Expected, is SendEvent.Picked, SendEvent.Abandoned, is SendEvent.Sent, SendEvent.Failed, SendEvent.Closed -> this
}

private fun SendPhase.Submitting.submittingOn(event: SendEvent): SendPhase = when (event) {
    is SendEvent.Sent -> media?.let { SendPhase.Closing(event.shown, it) } ?: SendPhase.Idle
    SendEvent.Failed -> media?.let { SendPhase.Open(it) } ?: SendPhase.Idle
    is SendEvent.Expected, is SendEvent.Picked, SendEvent.Abandoned, SendEvent.Cleared, is SendEvent.Dismissed, SendEvent.Submitted, SendEvent.Closed -> this
}

val SendPhase.pending: PendingMedia? get() = when (this) {
    is SendPhase.Open -> media
    is SendPhase.Submitting -> media
    SendPhase.Idle, is SendPhase.Preparing, is SendPhase.Closing, is SendPhase.Dismissed -> null
}

val SendPhase.drawn: PendingMedia? get() = when (this) {
    is SendPhase.Closing -> media
    is SendPhase.Dismissed -> media
    SendPhase.Idle, is SendPhase.Preparing, is SendPhase.Open, is SendPhase.Submitting -> pending
}

fun SendPhase.shownIn(live: PostUiState): PostUiState? = when (this) {
    SendPhase.Idle -> null
    is SendPhase.Preparing, is SendPhase.Open -> live
    is SendPhase.Submitting -> live.takeIf { media != null }
    is SendPhase.Closing -> over(live)
    is SendPhase.Dismissed -> over(live)
}
