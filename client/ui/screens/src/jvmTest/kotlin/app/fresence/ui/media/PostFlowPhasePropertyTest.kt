package app.fresence.ui.media

import app.fresence.model.LocalFile
import app.fresence.model.UploadId
import app.fresence.ui.platform.VideoFile
import app.fresence.uikit.PhaseProperty
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PostFlowPhasePropertyTest {
    private val eventKinds: List<KClass<out FlowEvent>> = listOf(
        PostEvent.MenuToggled::class,
        PostEvent.MenuOpened::class,
        PostEvent.MenuClosed::class,
        PostEvent.Arrived::class,
        PostEvent.Landed::class,
        PostEvent.Staged::class,
        PostEvent.ArrivalFinished::class,
        PostEvent.VideoPicked::class,
        PostEvent.VideoClosed::class,
        SendEvent.Expected::class,
        SendEvent.Picked::class,
        SendEvent.Abandoned::class,
        SendEvent.Cleared::class,
        SendEvent.Dismissed::class,
        SendEvent.Submitted::class,
        SendEvent.Sent::class,
        SendEvent.Failed::class,
        SendEvent.Closed::class,
        SendEvent.Released::class,
    )

    private val holds = List(2) { CompletableDeferred<Unit>() }
    private val medias = listOf(PendingMedia(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO), PendingMedia(LocalFile("/tmp/b.mp4"), Kind.KIND_CLIP))
    private val videos = listOf(VideoFile("/tmp/v1.mp4", 30.seconds, 1280, 720), VideoFile("/tmp/v2.mp4", 40.seconds, 720, 1280))
    private val shown = listOf(PostUiState(), PostUiState(count = 1))
    private val sents = medias.mapIndexed { i, media -> MediaEvent.Sent(media, emptyList(), i == 0, UploadId("up$i")) }

    private fun event(kind: KClass<out FlowEvent>, random: Random): FlowEvent = when (kind) {
        PostEvent.MenuToggled::class -> PostEvent.MenuToggled
        PostEvent.MenuOpened::class -> PostEvent.MenuOpened
        PostEvent.MenuClosed::class -> PostEvent.MenuClosed
        PostEvent.Arrived::class -> PostEvent.Arrived(sents.random(random))
        PostEvent.Landed::class -> PostEvent.Landed(random.nextInt(3) / 2f)
        PostEvent.Staged::class -> PostEvent.Staged(ArrivalStage.entries.random(random))
        PostEvent.ArrivalFinished::class -> PostEvent.ArrivalFinished
        PostEvent.VideoPicked::class -> PostEvent.VideoPicked(videos.random(random))
        PostEvent.VideoClosed::class -> PostEvent.VideoClosed
        SendEvent.Expected::class -> SendEvent.Expected(medias.random(random).kind)
        SendEvent.Picked::class -> SendEvent.Picked(medias.random(random), holds.plus(null).random(random))
        SendEvent.Abandoned::class -> SendEvent.Abandoned
        SendEvent.Cleared::class -> SendEvent.Cleared
        SendEvent.Dismissed::class -> SendEvent.Dismissed(shown.random(random))
        SendEvent.Submitted::class -> SendEvent.Submitted
        SendEvent.Sent::class -> SendEvent.Sent(shown.random(random))
        SendEvent.Failed::class -> SendEvent.Failed
        SendEvent.Closed::class -> SendEvent.Closed
        else -> SendEvent.Released(holds.random(random))
    }

    private fun phaseKey(flow: PostFlow): Any = Triple(flow.post.menuOpen, flow.post.arrival::class, flow.send::class)

    private fun settled(stage: ArrivalStage, stepFlying: Boolean) = when {
        stepFlying && stage == ArrivalStage.LANDED -> ArrivalStage.BEHIND_STEP
        !stepFlying && stage == ArrivalStage.BEHIND_STEP -> ArrivalStage.LANDED
        else -> stage
    }

    private fun expectedSend(before: SendPhase, event: SendEvent): SendPhase = when {
        event is SendEvent.Expected && before !is SendPhase.Submitting -> SendPhase.Preparing(event.kind)
        event is SendEvent.Picked && before !is SendPhase.Submitting -> SendPhase.Open(event.media, event.hold, committed = event.hold != null)
        event is SendEvent.Abandoned && before is SendPhase.Preparing -> SendPhase.Idle
        event is SendEvent.Cleared && (before is SendPhase.Preparing || before is SendPhase.Open) -> SendPhase.Idle
        event is SendEvent.Dismissed && before is SendPhase.Open -> SendPhase.Dismissed(event.shown, before.media, before.hold)
        event is SendEvent.Submitted && before is SendPhase.Idle -> SendPhase.Submitting(null)
        event is SendEvent.Submitted && before is SendPhase.Open -> SendPhase.Submitting(before.media, before.hold)
        event is SendEvent.Sent && before is SendPhase.Submitting -> before.media?.let { SendPhase.Closing(event.shown, it) } ?: SendPhase.Idle
        event is SendEvent.Failed && before is SendPhase.Submitting -> before.media?.let { SendPhase.Open(it, before.hold) } ?: SendPhase.Idle
        event is SendEvent.Closed && (before is SendPhase.Closing || before is SendPhase.Dismissed) -> SendPhase.Idle
        event is SendEvent.Released && before is SendPhase.Open && before.hold === event.hold -> SendPhase.Idle
        event is SendEvent.Released && before is SendPhase.Submitting && before.hold === event.hold -> SendPhase.Submitting(null)
        else -> before
    }

    private fun expectedArrival(before: ArrivalPhase, event: FlowEvent, stepFlying: Boolean): ArrivalPhase {
        val raw = when {
            event is PostEvent.Arrived -> ArrivalPhase.Flying(event.sent)
            event is PostEvent.ArrivalFinished -> ArrivalPhase.None
            event is PostEvent.Landed && before is ArrivalPhase.Flying && before.stage == ArrivalStage.UPLOADING ->
                before.copy(stage = ArrivalStage.LANDED, uploaded = event.uploaded)
            event is PostEvent.Staged && before is ArrivalPhase.Flying -> before.copy(stage = event.stage)
            else -> before
        }
        return if (raw is ArrivalPhase.Flying) raw.copy(stage = settled(raw.stage, stepFlying)) else raw
    }

    private fun violation(step: (PostFlow, FlowEvent) -> PostFlow, before: PostFlow, event: FlowEvent): String? {
        val after = step(before, event)
        val was = before.post
        val now = after.post
        val stepRaised = event is SendEvent && after.send != before.send && (event is SendEvent.Expected || event is SendEvent.Picked)
        val menu = when (event) {
            PostEvent.MenuToggled -> !was.menuOpen
            PostEvent.MenuOpened -> true
            PostEvent.MenuClosed, is PostEvent.Arrived -> false
            else -> was.menuOpen && !stepRaised
        }
        val cutting = when {
            event is PostEvent.VideoPicked -> event.video
            event == PostEvent.VideoClosed -> null
            stepRaised && event is SendEvent.Picked && (event.media.kind == Kind.KIND_PHOTO || event.hold != null) -> null
            else -> was.cutting
        }
        val cutCovers = event is PostEvent.VideoPicked && before.send is SendPhase.Open
        return when {
            event is SendEvent && after.send != expectedSend(before.send, event) -> "$event gives ${after.send} from ${before.send}"
            event is PostEvent && after.send != (if (cutCovers) SendPhase.Idle else before.send) -> "$event moves send: ${before.send} to ${after.send}"
            now.menuOpen != (menu && cutting == null) -> "$event leaves the menu at ${now.menuOpen} over cutting $cutting, from $before"
            now.cutting != cutting -> "$event leaves cutting at ${now.cutting}"
            now.arrival != expectedArrival(was.arrival, event, after.send is SendPhase.Closing) ->
                "$event gives the arrival ${now.arrival} from ${was.arrival} beside ${after.send}"
            else -> null
        }
    }

    private val property = PhaseProperty<PostFlow, FlowEvent>(PostFlow(), eventKinds, ::event, ::phaseKey, ::violation)

    @Test
    fun theClipEditorDoesNotStayOverTheSendStepOfAPhotoPickedFromItsGallery() {
        val picking = PostFlow(post = PostPhase.Closed(cutting = videos[0])).on(SendEvent.Expected(Kind.KIND_PHOTO))

        assertEquals(videos[0], picking.on(SendEvent.Abandoned).post.cutting)
        assertNull(picking.on(SendEvent.Picked(medias[0])).post.cutting)
    }

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = property.hunt(PostFlow::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val sends = listOf(
            SendPhase.Idle::class,
            SendPhase.Preparing::class,
            SendPhase.Open::class,
            SendPhase.Submitting::class,
            SendPhase.Closing::class,
            SendPhase.Dismissed::class,
        )
        val arrivals = listOf(ArrivalPhase.None::class, ArrivalPhase.Flying::class)
        val every: Set<Pair<Any, KClass<*>>> = listOf(true, false)
            .flatMap { menu -> arrivals.flatMap { arrival -> sends.flatMap { send -> eventKinds.map { Triple(menu, arrival, send) to it } } } }
            .toSet()
        assertEquals(emptySet(), every - visited)
    }

    private fun found(step: (PostFlow, FlowEvent) -> PostFlow, atMost: Int) =
        assertTrue(checkNotNull(property.hunt(step, SEED, RUNS, RUN_LENGTH)).events.size <= atMost)

    @Test
    fun aFlowThatLetsALandingStayLandedBehindAFlyingStepIsFound() {
        found({ flow, event ->
            when (event) {
                is PostEvent -> PostFlow(flow.post.on(event), flow.send)
                is SendEvent -> PostFlow(flow.post, flow.send.on(event))
            }
        }, 6)
    }

    @Test
    fun aFlowThatKeepsTheMenuOpenWhenASendStepRisesIsFound() {
        found({ flow, event ->
            flow.on(event).let { if (event is SendEvent.Picked && flow.post.menuOpen) it.copy(post = it.post.on(PostEvent.MenuOpened)) else it }
        }, 3)
    }

    @Test
    fun aFlowThatKeepsTheMenuOpenOverAnArrivingPostIsFound() {
        found({ flow, event ->
            flow.on(event).let { if (event is PostEvent.Arrived && flow.post.menuOpen) it.copy(post = it.post.on(PostEvent.MenuOpened)) else it }
        }, 3)
    }

    @Test
    fun aFlowThatDropsTheMediaOfAFailedSendIsFound() {
        found({ flow, event ->
            flow.on(event).let { if (event == SendEvent.Failed && flow.send is SendPhase.Submitting) it.copy(send = SendPhase.Idle) else it }
        }, 5)
    }

    @Test
    fun aFlowWhereAnyReleaseClosesTheOpenStepIsFound() {
        found({ flow, event ->
            flow.on(event).let { if (event is SendEvent.Released && flow.send is SendPhase.Open) it.copy(send = SendPhase.Idle) else it }
        }, 4)
    }

    @Test
    fun aFlowWhereALateLandedOverwritesTheProgressIsFound() {
        found({ flow, event ->
            flow.on(event).let { next ->
                val arrival = next.post.arrival
                if (event is PostEvent.Landed && arrival is ArrivalPhase.Flying && arrival.stage != ArrivalStage.UPLOADING) {
                    next.copy(
                        post = next.post.on(PostEvent.Staged(arrival.stage)).let {
                            PostPhase.Closed(arrival.copy(uploaded = event.uploaded), it.cutting)
                        },
                    )
                } else {
                    next
                }
            }
        }, 6)
    }

    private companion object {
        const val SEED = 31
        const val RUNS = 6000
        const val RUN_LENGTH = 50
    }
}
