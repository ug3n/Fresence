package app.fresence.media

import app.fresence.media.ClipEvent.PlayerEnded
import app.fresence.media.ClipEvent.PlayerFailed
import app.fresence.media.ClipEvent.PlayerReached
import app.fresence.media.ClipEvent.Restarted
import app.fresence.media.ClipEvent.SeekBegan
import app.fresence.media.ClipEvent.SeekMoved
import app.fresence.media.ClipEvent.SeekReleased
import app.fresence.media.ClipEvent.Stepped
import app.fresence.media.ClipEvent.TileClosing
import app.fresence.media.ClipEvent.TileReopened
import app.fresence.media.ClipEvent.Toggle
import app.fresence.media.ClipPhase.Ended
import app.fresence.media.ClipPhase.Failed
import app.fresence.media.ClipPhase.Paused
import app.fresence.media.ClipPhase.Playing
import app.fresence.media.ClipPhase.Seeking
import app.fresence.media.ClipPhase.Suspended
import app.fresence.uikit.PhaseProperty
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ClipPhasePropertyTest {
    private val phaseKinds: List<KClass<out ClipPhase>> = listOf(Playing::class, Paused::class, Seeking::class, Suspended::class, Ended::class, Failed::class)
    private val eventKinds: List<KClass<out ClipEvent>> = listOf(
        Toggle::class,
        SeekBegan::class,
        SeekMoved::class,
        SeekReleased::class,
        PlayerReached::class,
        PlayerEnded::class,
        PlayerFailed::class,
        TileClosing::class,
        TileReopened::class,
        Restarted::class,
        Stepped::class,
    )

    private fun time(random: Random): Duration = random.nextInt(TIMES).seconds

    private fun event(kind: KClass<out ClipEvent>, random: Random): ClipEvent = when (kind) {
        Toggle::class -> Toggle(time(random))
        SeekBegan::class -> SeekBegan(time(random), random.nextInt(IDS))
        SeekMoved::class -> SeekMoved(time(random), random.nextInt(IDS))
        SeekReleased::class -> SeekReleased
        PlayerReached::class -> PlayerReached(random.nextInt(IDS), time(random))
        PlayerEnded::class -> PlayerEnded(random.nextBoolean())
        PlayerFailed::class -> PlayerFailed
        TileClosing::class -> TileClosing(time(random))
        TileReopened::class -> TileReopened
        Restarted::class -> Restarted(time(random))
        else -> Stepped
    }

    private fun phaseKey(phase: ClipPhase): Any = if (phase is Seeking) Triple(Seeking::class, phase.dragging, phase.reached) else phase::class

    private val terminal: (ClipPhase) -> Boolean = { it is Ended || it is Failed }

    private fun violation(step: (ClipPhase, ClipEvent) -> ClipPhase, before: ClipPhase, event: ClipEvent): String? {
        val after = step(before, event)
        val settles = { phase: Seeking ->
            val released = step(phase, SeekReleased)
            step(released, PlayerReached(phase.id, Duration.ZERO))
        }
        return when {
            after is Seeking && after.reached && !after.dragging -> "a reached seek that is not dragged is stuck: $event moves $before to $after"
            terminal(before) && event !is Restarted && event !is Stepped && after != before -> "$event moves the finished $before to $after"
            event is Restarted && after != Playing(event.at) -> "a restart from $before gives $after"
            event is Stepped && after != Playing(Duration.ZERO) -> "a step from $before gives $after"
            event is PlayerFailed && !terminal(before) && after != Failed -> "a player failure in $before gives $after"
            event is TileClosing && (before is Playing || before is Paused || before is Seeking) && after != Suspended(event.at, resumeOf(before)) ->
                "a closing tile turns $before into $after"
            event is TileReopened && before !is Suspended && after != before -> "a reopen changes $before to $after"
            event is TileReopened && before is Suspended && after != (if (before.resume) Playing(before.at) else Paused(before.at)) ->
                "a reopen of $before gives $after"
            before is Suspended &&
                (event is Toggle || event is SeekBegan || event is SeekMoved || event is SeekReleased || event is PlayerReached || event is TileClosing) &&
                after != before -> "a suspended clip reacts to $event: $before to $after"
            event is Toggle && before is Playing && after != Paused(event.at) -> "a toggle of $before gives $after"
            event is Toggle && before is Paused && after != Playing(before.at) -> "a toggle of $before gives $after"
            event is SeekBegan && (before is Playing || before is Paused) &&
                after != Seeking(event.to, event.id, dragging = true, reached = false, resume = before is Playing) -> "a seek from $before gives $after"
            event is PlayerReached && before is Seeking && event.id != before.id && after != before -> "a stale report $event moves $before to $after"
            event is SeekMoved && before is Seeking && !before.dragging && after != before -> "a move after the release changes $before to $after"
            after is Seeking && settles(after).let { it !is Playing && it !is Paused } -> "$after never settles after a release and a report"
            after is Seeking && settles(after).let { if (it is Playing) !after.resume else after.resume } -> "$after settles against its resume flag"
            else -> null
        }
    }

    private fun resumeOf(phase: ClipPhase): Boolean = when (phase) {
        is Playing -> true
        is Seeking -> phase.resume
        else -> false
    }

    private val property = PhaseProperty(Playing(Duration.ZERO), eventKinds, ::event, ::phaseKey, ::violation)

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = property.hunt(ClipPhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val every = phaseKinds.flatMap { phase -> eventKinds.map { phase to it } }.toSet()
        val seen = visited.map { (key, kind) -> (if (key is Triple<*, *, *>) key.first else key) to kind }.toSet()
        assertEquals(every, seen)
    }

    @Test
    fun aTableThatReopensAClosedTileWithoutItsResumeFlagIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Suspended && event is TileReopened) Playing(phase.at) else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 4, "shrunk to ${found.events}")
    }

    @Test
    fun aTableThatLetsAFinishedClipToggleIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Ended && event is Toggle) Paused(event.at) else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 4, "shrunk to ${found.events}")
    }

    @Test
    fun aTableThatTrustsAStaleSeekReportIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Seeking &&
                event is PlayerReached
            ) {
                (if (phase.dragging) phase.copy(reached = true) else ClipPhase.Playing(event.at))
            } else {
                phase.on(event)
            }
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 4, "shrunk to ${found.events}")
    }

    @Test
    fun aTableThatKeepsAReachedSeekAfterTheReleaseIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Seeking && event is SeekReleased) phase.copy(dragging = false) else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 5, "shrunk to ${found.events}")
    }

    @Test
    fun aTableThatSeeksFromASuspendedClipIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Suspended &&
                event is SeekBegan
            ) {
                Seeking(event.to, event.id, dragging = true, reached = false, resume = phase.resume)
            } else {
                phase.on(event)
            }
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 4, "shrunk to ${found.events}")
    }

    @Test
    fun aTableThatFailsAFinishedClipIsFound() {
        val broken = { phase: ClipPhase, event: ClipEvent ->
            if (phase is Ended && event is PlayerFailed) Failed else phase.on(event)
        }
        val found = checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH))
        assertTrue(found.events.size <= 4, "shrunk to ${found.events}")
    }

    private companion object {
        const val SEED = 17
        const val RUNS = 400
        const val RUN_LENGTH = 40
        const val TIMES = 4
        const val IDS = 3
    }
}
