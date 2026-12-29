package app.fresence.ui.media

import androidx.compose.runtime.Immutable
import app.fresence.ui.platform.VideoFile
import fresence.media.v1.Kind

@Immutable
sealed interface ArrivalPhase {
    data object None : ArrivalPhase

    data class Flying(val sent: MediaEvent.Sent, val stage: ArrivalStage = ArrivalStage.UPLOADING, val uploaded: Float = 0f) : ArrivalPhase
}

sealed interface PostPhase {
    val arrival: ArrivalPhase
    val cutting: VideoFile?

    val menuOpen: Boolean get() = this is MenuOpen
    val arriving: Boolean get() = arrival is ArrivalPhase.Flying

    data class Closed(override val arrival: ArrivalPhase = ArrivalPhase.None, override val cutting: VideoFile? = null) : PostPhase

    data class MenuOpen(override val arrival: ArrivalPhase = ArrivalPhase.None) : PostPhase {
        override val cutting: VideoFile? get() = null
    }
}

sealed interface FlowEvent

sealed interface PostEvent : FlowEvent {
    data object MenuToggled : PostEvent

    data object MenuOpened : PostEvent

    data object MenuClosed : PostEvent

    data class Arrived(val sent: MediaEvent.Sent, val closesMenu: Boolean = true) : PostEvent

    data class Landed(val uploaded: Float) : PostEvent

    data class Staged(val stage: ArrivalStage) : PostEvent

    data object ArrivalFinished : PostEvent

    data class VideoPicked(val video: VideoFile) : PostEvent

    data object VideoClosed : PostEvent
}

private fun PostPhase.with(menuOpen: Boolean = this.menuOpen, arrival: ArrivalPhase = this.arrival, cutting: VideoFile? = this.cutting): PostPhase =
    if (menuOpen && cutting == null) PostPhase.MenuOpen(arrival) else PostPhase.Closed(arrival, cutting)

fun PostPhase.on(event: PostEvent): PostPhase = when (event) {
    PostEvent.MenuToggled -> with(menuOpen = !menuOpen)
    PostEvent.MenuOpened -> with(menuOpen = true)
    PostEvent.MenuClosed -> with(menuOpen = false)
    is PostEvent.Arrived -> with(menuOpen = menuOpen && !event.closesMenu, arrival = ArrivalPhase.Flying(event.sent))
    PostEvent.ArrivalFinished -> with(arrival = ArrivalPhase.None)
    is PostEvent.Landed -> flying { if (it.stage == ArrivalStage.UPLOADING) it.copy(stage = ArrivalStage.LANDED, uploaded = event.uploaded) else it }
    is PostEvent.Staged -> flying { it.copy(stage = event.stage) }
    is PostEvent.VideoPicked -> with(cutting = event.video)
    PostEvent.VideoClosed -> with(cutting = null)
}

private fun PostPhase.flying(move: (ArrivalPhase.Flying) -> ArrivalPhase.Flying): PostPhase {
    val flying = arrival as? ArrivalPhase.Flying ?: return this
    val moved = move(flying)
    return if (moved == flying) this else with(arrival = moved)
}

@Immutable
data class PostFlow(val post: PostPhase = PostPhase.Closed(), val send: SendPhase = SendPhase.Idle)

fun PostFlow.on(event: FlowEvent): PostFlow = when (event) {
    is PostEvent -> PostFlow(post.on(event), if (event is PostEvent.VideoPicked && send is SendPhase.Open) SendPhase.Idle else send)
    is SendEvent -> {
        val next = send.on(event)
        val stepRaised = next != send && (event is SendEvent.Expected || event is SendEvent.Picked)
        val raised = if (stepRaised) post.on(PostEvent.MenuClosed) else post
        // The clip editor sends clips only: a photo taken while it is up replaces the video being cut.
        val replacesCut = stepRaised && event is SendEvent.Picked && event.media.kind == Kind.KIND_PHOTO
        PostFlow(if (replacesCut) raised.on(PostEvent.VideoClosed) else raised, next)
    }
}.landingBehindTheStep()

private fun PostFlow.landingBehindTheStep(): PostFlow {
    val flying = post.arrival as? ArrivalPhase.Flying ?: return this
    val stepFlying = send is SendPhase.Closing
    val stage = when {
        stepFlying && flying.stage == ArrivalStage.LANDED -> ArrivalStage.BEHIND_STEP
        !stepFlying && flying.stage == ArrivalStage.BEHIND_STEP -> ArrivalStage.LANDED
        else -> return this
    }
    return copy(post = post.on(PostEvent.Staged(stage)))
}
