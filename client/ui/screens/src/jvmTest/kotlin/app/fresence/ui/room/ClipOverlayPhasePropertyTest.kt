package app.fresence.ui.room

import app.fresence.ui.room.clip.ClipOverlayEvent
import app.fresence.ui.room.clip.ClipOverlayPhase
import app.fresence.ui.room.clip.ClipSendEvent
import app.fresence.ui.room.clip.ClipSendPhase
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.FinishedClip
import app.fresence.ui.room.clip.flying
import app.fresence.ui.room.clip.on
import app.fresence.ui.room.clip.trimming
import app.fresence.uikit.PhaseProperty
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipOverlayPhasePropertyTest {
    private val overlayKinds: List<KClass<out ClipOverlayEvent>> = listOf(
        ClipOverlayEvent.Shown::class,
        ClipOverlayEvent.Locked::class,
        ClipOverlayEvent.EditToggled::class,
        ClipOverlayEvent.EditClosed::class,
    )
    private val sendKinds: List<KClass<out ClipSendEvent>> = listOf(ClipSendEvent.Departed::class, ClipSendEvent.Refused::class)

    private fun overlayEvent(kind: KClass<out ClipOverlayEvent>, random: Random): ClipOverlayEvent = when (kind) {
        ClipOverlayEvent.Shown::class -> ClipOverlayEvent.Shown(ClipStage.entries.random(random))
        ClipOverlayEvent.Locked::class -> ClipOverlayEvent.Locked
        ClipOverlayEvent.EditToggled::class -> ClipOverlayEvent.EditToggled
        else -> ClipOverlayEvent.EditClosed
    }

    private fun sendEvent(kind: KClass<out ClipSendEvent>, random: Random): ClipSendEvent = when (kind) {
        ClipSendEvent.Departed::class -> ClipSendEvent.Departed
        else -> ClipSendEvent.Refused(listOf(null, FinishedClip("a.mp4", null), FinishedClip("b.mp4", null)).random(random))
    }

    private fun overlayViolation(step: (ClipOverlayPhase, ClipOverlayEvent) -> ClipOverlayPhase, before: ClipOverlayPhase, event: ClipOverlayEvent): String? {
        val after = step(before, event)
        val stage = (event as? ClipOverlayEvent.Shown)?.stage
        return when {
            after.trimming && after !is ClipOverlayPhase.Reviewing -> "$after trims outside a review"
            stage == ClipStage.HOLDING && after != ClipOverlayPhase.Docked -> "a holding gesture gives $after from $before"
            stage == ClipStage.REVIEWING && before is ClipOverlayPhase.Reviewing && after != before -> "a shown review changes $before to $after"
            stage == ClipStage.REVIEWING && before !is ClipOverlayPhase.Reviewing && after != ClipOverlayPhase.Reviewing(
                trimming = false,
            ) -> "a review from $before gives $after"
            stage in INERT_STAGES && after != before -> "the stage $stage changes $before to $after"
            event is ClipOverlayEvent.Locked && before is ClipOverlayPhase.Reviewing && after != ClipOverlayPhase.Ready -> "a lock turns $before into $after"
            event is ClipOverlayEvent.Locked && before !is ClipOverlayPhase.Reviewing && after != before -> "a lock changes $before to $after"
            event is ClipOverlayEvent.EditToggled && before is ClipOverlayPhase.Reviewing && after != before.copy(
                trimming = !before.trimming,
            ) -> "a toggle gives $after from $before"
            event is ClipOverlayEvent.EditToggled && before !is ClipOverlayPhase.Reviewing && after != before -> "a toggle changes $before to $after"
            event is ClipOverlayEvent.EditClosed && before is ClipOverlayPhase.Reviewing && after != ClipOverlayPhase.Reviewing(
                trimming = false,
            ) -> "a close gives $after from $before"
            event is ClipOverlayEvent.EditClosed && before !is ClipOverlayPhase.Reviewing && after != before -> "a close changes $before to $after"
            step(after, ClipOverlayEvent.EditClosed).trimming -> "$after keeps the trim panel after it was closed"
            else -> null
        }
    }

    private fun sendViolation(step: (ClipSendPhase, ClipSendEvent) -> ClipSendPhase, before: ClipSendPhase, event: ClipSendEvent): String? {
        val after = step(before, event)
        return when {
            event is ClipSendEvent.Departed && after != ClipSendPhase.Flying(before.kept) -> "a departure gives $after from $before"
            event is ClipSendEvent.Refused && after.flying -> "a refusal leaves $before flying: $after"
            event is ClipSendEvent.Refused && event.finished != null && after != ClipSendPhase.Unsent(event.finished) ->
                "a refusal of ${event.finished} gives $after"
            event is ClipSendEvent.Refused && event.finished == null && after.kept != before.kept -> "an anonymous refusal loses ${before.kept}: $after"
            event is ClipSendEvent.Refused && after.kept == null && after != ClipSendPhase.Idle -> "$after keeps nothing but is not idle"
            before.kept != null && event is ClipSendEvent.Departed && after.kept != before.kept -> "a departure drops ${before.kept}"
            else -> null
        }
    }

    private val overlay =
        PhaseProperty<ClipOverlayPhase, ClipOverlayEvent>(ClipOverlayPhase.Ready, overlayKinds, ::overlayEvent, violation = ::overlayViolation)
    private val send = PhaseProperty<ClipSendPhase, ClipSendEvent>(ClipSendPhase.Idle, sendKinds, ::sendEvent, violation = ::sendViolation)

    @Test
    fun seededRunsOfEventsKeepEveryOverlayInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = overlay.hunt(ClipOverlayPhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val phases: List<Any> = listOf(ClipOverlayPhase.Ready::class, ClipOverlayPhase.Docked::class, ClipOverlayPhase.Reviewing::class)
        val every: Set<Pair<Any, KClass<*>>> = phases.flatMap { phase -> overlayKinds.map { phase to it } }.toSet()
        assertEquals(every, visited)
    }

    @Test
    fun seededRunsOfSendEventsKeepEverySendInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = send.hunt(ClipSendPhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val phases: List<Any> = listOf(ClipSendPhase.Idle::class, ClipSendPhase.Flying::class, ClipSendPhase.Unsent::class)
        val every: Set<Pair<Any, KClass<*>>> = phases.flatMap { phase -> sendKinds.map { phase to it } }.toSet()
        assertEquals(every, visited)
    }

    @Test
    fun anOverlayThatKeepsTheTrimPanelOnLockIsFound() {
        val broken = { phase: ClipOverlayPhase, event: ClipOverlayEvent ->
            if (phase is ClipOverlayPhase.Reviewing && event is ClipOverlayEvent.Locked) phase else phase.on(event)
        }
        assertTrue(checkNotNull(overlay.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun anOverlayThatTrimsWhileDockedIsFound() {
        val broken = { phase: ClipOverlayPhase, event: ClipOverlayEvent ->
            if (phase == ClipOverlayPhase.Docked && event is ClipOverlayEvent.EditToggled) ClipOverlayPhase.Reviewing(trimming = true) else phase.on(event)
        }
        assertTrue(checkNotNull(overlay.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun anOverlayThatResetsTheTrimPanelOnAShownReviewIsFound() {
        val broken = { phase: ClipOverlayPhase, event: ClipOverlayEvent ->
            if (event is ClipOverlayEvent.Shown && event.stage == ClipStage.REVIEWING) ClipOverlayPhase.Reviewing(trimming = false) else phase.on(event)
        }
        assertTrue(checkNotNull(overlay.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aCloseThatLeavesTheTrimPanelOpenIsFound() {
        val broken = { phase: ClipOverlayPhase, event: ClipOverlayEvent ->
            if (event is ClipOverlayEvent.EditClosed) phase else phase.on(event)
        }
        assertTrue(checkNotNull(overlay.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aSendThatForgetsTheUnsentFileOnDepartureIsFound() {
        val broken = { phase: ClipSendPhase, event: ClipSendEvent ->
            if (phase is ClipSendPhase.Unsent && event is ClipSendEvent.Departed) ClipSendPhase.Flying(null) else phase.on(event)
        }
        assertTrue(checkNotNull(send.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aSendThatLosesTheKeptFileOnAnAnonymousRefusalIsFound() {
        val broken = { phase: ClipSendPhase, event: ClipSendEvent ->
            if (event is ClipSendEvent.Refused && event.finished == null) ClipSendPhase.Idle else phase.on(event)
        }
        assertTrue(checkNotNull(send.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    private companion object {
        val INERT_STAGES = ClipStage.entries - ClipStage.HOLDING - ClipStage.REVIEWING
        const val SEED = 5
        const val RUNS = 400
        const val RUN_LENGTH = 30
    }
}
