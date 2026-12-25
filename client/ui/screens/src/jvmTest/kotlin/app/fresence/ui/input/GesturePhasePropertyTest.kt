package app.fresence.ui.input

import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureEvent
import app.fresence.uikit.GesturePhase
import app.fresence.uikit.GestureStep
import app.fresence.uikit.PhaseProperty
import app.fresence.uikit.on
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GesturePhasePropertyTest {
    private val eventKinds: List<KClass<out GestureEvent>> = listOf(
        GestureEvent.Down::class,
        GestureEvent.Slop::class,
        GestureEvent.Hold::class,
        GestureEvent.Up::class,
        GestureEvent.Cancel::class,
        GestureEvent.SecondFinger::class,
        GestureEvent.Settled::class,
    )

    private fun event(kind: KClass<out GestureEvent>, random: Random): GestureEvent = when (kind) {
        GestureEvent.Down::class -> GestureEvent.Down
        GestureEvent.Slop::class -> GestureEvent.Slop
        GestureEvent.Hold::class -> GestureEvent.Hold
        GestureEvent.Up::class -> GestureEvent.Up
        GestureEvent.Cancel::class -> GestureEvent.Cancel
        GestureEvent.SecondFinger::class -> GestureEvent.SecondFinger
        else -> GestureEvent.Settled
    }

    private fun violation(liftOnHold: Boolean, step: (GestureStep, GestureEvent) -> GestureStep, before: GestureStep, event: GestureEvent): String? {
        val was = before.phase
        val after = step(before, event)
        val now = after.phase
        val touching = was == GesturePhase.Charging || was == GesturePhase.Holding
        return when {
            after.effect == GestureEffect.Tapped && !(was == GesturePhase.Charging && event == GestureEvent.Up) -> "$event over $was ends as a tap"
            after.effect == GestureEffect.Held && !(was == GesturePhase.Holding && event == GestureEvent.Up) -> "$event over $was ends as a hold"
            after.effect == GestureEffect.Released && !(was == GesturePhase.Dragging && event == GestureEvent.Up) -> "$event over $was releases a drag"
            after.effect == GestureEffect.DragStart && (now != GesturePhase.Dragging || was == GesturePhase.Dragging) ->
                "$event over $was starts a drag into $now"
            now == GesturePhase.Dragging && was != GesturePhase.Dragging && after.effect != GestureEffect.DragStart ->
                "$event enters a drag from $was with ${after.effect}"
            touching && (event == GestureEvent.Cancel || event == GestureEvent.SecondFinger) && after != GestureStep(
                GesturePhase.Idle,
                GestureEffect.Cancelled,
            ) ->
                "$event over $was gives $after"
            was == GesturePhase.Idle && event == GestureEvent.Down && after != GestureStep(
                GesturePhase.Charging,
                GestureEffect.Press,
            ) -> "a down at rest gives $after"
            was == GesturePhase.Idle && event != GestureEvent.Down && after != GestureStep(GesturePhase.Idle) -> "$event at rest gives $after"
            was == GesturePhase.Charging && event == GestureEvent.Up && after != GestureStep(
                GesturePhase.Idle,
                GestureEffect.Tapped,
            ) -> "an up of a charge gives $after"
            was == GesturePhase.Holding && event == GestureEvent.Up && after != GestureStep(
                GesturePhase.Idle,
                GestureEffect.Held,
            ) -> "an up of a hold gives $after"
            was == GesturePhase.Charging && event == GestureEvent.Hold && after != holdOf(liftOnHold) -> "a hold gives $after with lift $liftOnHold"
            was == GesturePhase.Charging && event == GestureEvent.Slop && after != slopOf(liftOnHold) -> "a slop gives $after with lift $liftOnHold"
            was == GesturePhase.Holding && event == GestureEvent.Slop && after != GestureStep(
                GesturePhase.Dragging,
                GestureEffect.DragStart,
            ) -> "a slop of a hold gives $after"
            was == GesturePhase.Dragging && event == GestureEvent.Up && after != GestureStep(
                GesturePhase.Settling,
                GestureEffect.Released,
            ) -> "an up of a drag gives $after"
            was == GesturePhase.Dragging && event == GestureEvent.Cancel && after != GestureStep(
                GesturePhase.Settling,
                GestureEffect.Cancelled,
            ) -> "a cancel of a drag gives $after"
            was == GesturePhase.Dragging && event != GestureEvent.Up && event != GestureEvent.Cancel && after != GestureStep(GesturePhase.Dragging) ->
                "$event over a drag gives $after"
            was == GesturePhase.Settling && event == GestureEvent.Down && after != GestureStep(
                GesturePhase.Charging,
                GestureEffect.Catch,
            ) -> "a catch gives $after"
            was == GesturePhase.Settling && event == GestureEvent.Settled && after != GestureStep(GesturePhase.Idle) -> "a settled drag gives $after"
            was == GesturePhase.Settling && event != GestureEvent.Down && event != GestureEvent.Settled && after != GestureStep(GesturePhase.Settling) ->
                "$event over a settle gives $after"
            !liftOnHold && now == GesturePhase.Holding && was == GesturePhase.Holding && after.effect != GestureEffect.None ->
                "$event over a hold has ${after.effect}"
            liftOnHold && now == GesturePhase.Holding -> "a lifting gesture holds"
            else -> null
        }
    }

    private fun holdOf(liftOnHold: Boolean) = if (liftOnHold) GestureStep(GesturePhase.Dragging, GestureEffect.DragStart) else GestureStep(GesturePhase.Holding)

    private fun slopOf(liftOnHold: Boolean) =
        if (liftOnHold) GestureStep(GesturePhase.Idle, GestureEffect.Cancelled) else GestureStep(GesturePhase.Dragging, GestureEffect.DragStart)

    private fun property(liftOnHold: Boolean) = PhaseProperty<GestureStep, GestureEvent>(
        GestureStep(GesturePhase.Idle),
        eventKinds,
        ::event,
        { step: GestureStep -> step.phase },
    ) { step, before, event -> violation(liftOnHold, step, before, event) }

    private fun table(liftOnHold: Boolean): (GestureStep, GestureEvent) -> GestureStep = { step, event -> step.phase.on(event, liftOnHold) }

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        for (liftOnHold in listOf(false, true)) {
            val visited = mutableSetOf<Pair<Any, KClass<*>>>()
            val found = property(liftOnHold).hunt(table(liftOnHold), SEED, RUNS, RUN_LENGTH, visited)
            assertNull(found, found?.toString())
            val phases = GesturePhase.entries.filter { !liftOnHold || it != GesturePhase.Holding }
            val every: Set<Pair<Any, KClass<*>>> = phases.flatMap { phase -> eventKinds.map { phase to it } }.toSet()
            assertEquals(every, visited, "lift on hold $liftOnHold")
        }
    }

    private fun found(liftOnHold: Boolean, step: (GestureStep, GestureEvent) -> GestureStep, atMost: Int) =
        assertTrue(checkNotNull(property(liftOnHold).hunt(step, SEED, RUNS, RUN_LENGTH)).events.size <= atMost)

    @Test
    fun aTableWhereASecondFingerEndsAsATapIsFound() {
        found(false, { step, event ->
            if (step.phase == GesturePhase.Charging &&
                event == GestureEvent.SecondFinger
            ) {
                GestureStep(GesturePhase.Idle, GestureEffect.Tapped)
            } else {
                step.phase.on(event)
            }
        }, 3)
    }

    @Test
    fun aTableWhereAReleasedDragSkipsTheSettleIsFound() {
        found(false, { step, event ->
            if (step.phase == GesturePhase.Dragging &&
                event == GestureEvent.Up
            ) {
                GestureStep(GesturePhase.Idle, GestureEffect.Released)
            } else {
                step.phase.on(event)
            }
        }, 4)
    }

    @Test
    fun aTableThatIgnoresACatchOfASettlingDragIsFound() {
        found(false, { step, event ->
            if (step.phase == GesturePhase.Settling && event == GestureEvent.Down) step else step.phase.on(event)
        }, 5)
    }

    @Test
    fun aTableWhereASlopStartsTheDragOfALiftingTouchIsFound() {
        found(true, { step, event ->
            if (step.phase == GesturePhase.Charging &&
                event == GestureEvent.Slop
            ) {
                GestureStep(GesturePhase.Dragging, GestureEffect.DragStart)
            } else {
                step.phase.on(event, true)
            }
        }, 3)
    }

    @Test
    fun aTableWhereACancelDuringADragEndsWithNoEffectIsFound() {
        found(false, { step, event ->
            if (step.phase == GesturePhase.Dragging && event == GestureEvent.Cancel) GestureStep(GesturePhase.Settling) else step.phase.on(event)
        }, 4)
    }

    private companion object {
        const val SEED = 31
        const val RUNS = 300
        const val RUN_LENGTH = 40
    }
}
