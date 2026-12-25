package app.fresence.media

import app.fresence.media.ViewerEvent.CloseAsked
import app.fresence.media.ViewerEvent.Landed
import app.fresence.media.ViewerEvent.OpenAsked
import app.fresence.media.ViewerEvent.PageMoving
import app.fresence.media.ViewerEvent.PageSettled
import app.fresence.media.ViewerPhase.Closed
import app.fresence.media.ViewerPhase.Closing
import app.fresence.media.ViewerPhase.Open
import app.fresence.media.ViewerPhase.Opening
import app.fresence.media.ViewerPhase.Paging
import app.fresence.uikit.PhaseProperty
import app.fresence.uikit.ddmin
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewerPhasePropertyTest {
    private val phaseKinds: List<KClass<out ViewerPhase>> = listOf(Closed::class, Opening::class, Open::class, Paging::class, Closing::class)
    private val eventKinds: List<KClass<out ViewerEvent>> = listOf(OpenAsked::class, PageMoving::class, PageSettled::class, CloseAsked::class, Landed::class)

    private fun event(kind: KClass<out ViewerEvent>, random: Random): ViewerEvent = when (kind) {
        OpenAsked::class -> OpenAsked(random.nextInt(PAGES))
        PageMoving::class -> PageMoving(random.nextInt(PAGES))
        PageSettled::class -> PageSettled(random.nextInt(PAGES))
        CloseAsked::class -> CloseAsked(random.nextBoolean())
        else -> Landed
    }

    private fun violation(step: (ViewerPhase, ViewerEvent) -> ViewerPhase, before: ViewerPhase, event: ViewerEvent): String? {
        val after = step(before, event)
        val dropped = before is Closing && event !is Landed && event !is OpenAsked && !(after is Closing && after.dragged == before.dragged)
        return when {
            after is Paging && after.from == after.to -> "$event leaves $before as the empty move $after"
            dropped -> "the closing overlay is dropped: $event moves $before to $after"
            before is Closing && event is Landed && after != Closed -> "the close flight lands in $after"
            before is Closing && event is OpenAsked && after != Opening(before.page) -> "a reopen turns $before into $after"
            after == Closed && before != Closed && !(before is Closing && event is Landed) -> "$event closes $before to $after with no landing"
            before.fullScreen && !after.fullScreen && !(before is Closing && event is Landed) -> "the overlay leaves the screen on $event: $before to $after"
            after is Closing && before !is Closing && event !is CloseAsked -> "$event closes $before to $after"
            after is Opening && before !is Opening && event !is OpenAsked -> "$event opens $before to $after"
            (before is Open || before is Paging) && event is OpenAsked && after != before -> "an open tap changes $before to $after"
            event is PageSettled && before != Closed && pageOf(after) != event.page -> "the pager settled on ${event.page} and $before became $after"
            step(after, CloseAsked(dragged = false)).let { step(it, Landed) } != Closed -> "$after cannot be closed by a close tap and a landing"
            else -> null
        }
    }

    private fun pageOf(phase: ViewerPhase): Int? = when (phase) {
        Closed -> null
        is Opening -> phase.page
        is Open -> phase.page
        is Paging -> phase.to
        is Closing -> phase.page
    }

    private val property = PhaseProperty(Closed, eventKinds, ::event, violation = ::violation)

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = property.hunt(ViewerPhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val every: Set<Pair<Any, KClass<*>>> = phaseKinds.flatMap { phase -> eventKinds.map { phase to it } }.toSet()
        assertEquals(every, visited)
    }

    @Test
    fun aTableThatDropsAClosingOverlayIsFoundAndShrunkToTheCloseTapAndTheSettle() {
        val broken = { phase: ViewerPhase, event: ViewerEvent ->
            if (phase is Closing && event is PageSettled) Closed else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 3, "shrunk to ${found.events}")
        assertTrue(found.events.last() is PageSettled && found.message.contains("dropped"), "${found.events}: ${found.message}")
    }

    @Test
    fun aTableThatReopensAClosingOverlayOnAnotherPageIsFound() {
        val broken = { phase: ViewerPhase, event: ViewerEvent ->
            if (phase is Closing && event is OpenAsked) Opening(event.page) else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 3, "shrunk to ${found.events}")
    }

    private class HostOp(val viewer: Int, val event: ViewerEvent)

    private fun hostEvents(random: Random): HostOp = HostOp(random.nextInt(VIEWERS), event(eventKinds.random(random), random))

    private fun hostStep(step: (ViewerPhase, ViewerEvent) -> ViewerPhase, phases: List<ViewerPhase>, op: HostOp): List<ViewerPhase> {
        val next = phases.toMutableList()
        next[op.viewer] = step(phases[op.viewer], op.event)
        if (op.event is OpenAsked && next[op.viewer] is Opening && phases[op.viewer] !is Opening) {
            for (other in next.indices) if (other != op.viewer && next[other].showing) next[other] = step(next[other], CloseAsked(dragged = false))
        }
        return next
    }

    private fun hostViolation(step: (ViewerPhase, ViewerEvent) -> ViewerPhase, before: List<ViewerPhase>, op: HostOp): String? {
        val after = hostStep(step, before, op)
        for (i in before.indices) {
            val was = before[i]
            val now = after[i]
            val landed = i == op.viewer && op.event is Landed
            if (was is Closing && !landed && !(now is Closing || now is Opening && i == op.viewer && op.event is OpenAsked)) {
                return "a tap or event on viewer ${op.viewer} (${op.event}) turns the closing viewer $i from $was to $now in $before"
            }
        }
        if (after.count { it.showing } > 1) return "${after.count { it.showing }} viewers show at once after ${op.event} on ${op.viewer}: $after"
        return null
    }

    private fun hostReplay(step: (ViewerPhase, ViewerEvent) -> ViewerPhase, ops: List<HostOp>): String? {
        var phases: List<ViewerPhase> = List(VIEWERS) { Closed }
        for (op in ops) {
            hostViolation(step, phases, op)?.let { return it }
            phases = hostStep(step, phases, op)
        }
        return null
    }

    private fun hostHunt(step: (ViewerPhase, ViewerEvent) -> ViewerPhase): List<HostOp>? {
        val random = Random(SEED)
        repeat(RUNS) {
            val ops = List(random.nextInt(1, RUN_LENGTH)) { hostEvents(random) }
            if (hostReplay(step, ops) != null) {
                return ddmin(ops) { hostReplay(step, it) != null }
            }
        }
        return null
    }

    @Test
    fun seededRunsOfSeveralViewersNeverDropAClosingOneAndShowAtMostOne() {
        val found = hostHunt(ViewerPhase::on)
        assertNull(found, found?.let { ops -> "shrunk to ${ops.map { it.viewer to it.event }}: ${hostReplay(ViewerPhase::on, ops)}" })
    }

    @Test
    fun aHostThatClosesEveryViewerOnATapIsFoundAndShrunkToTwoViewers() {
        val broken = { phase: ViewerPhase, event: ViewerEvent ->
            if (phase is Closing && event is OpenAsked) Closed else phase.on(event)
        }
        val found = checkNotNull(hostHunt(broken))
        assertTrue(found.size <= 4, "shrunk to ${found.map { it.viewer to it.event }}")
    }

    private companion object {
        const val VIEWERS = 2
        const val SEED = 659
        const val RUNS = 400
        const val RUN_LENGTH = 40
        const val PAGES = 4
    }
}
