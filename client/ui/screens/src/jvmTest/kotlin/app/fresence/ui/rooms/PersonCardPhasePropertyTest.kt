package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Offset
import app.fresence.card.tile.SeriesItem
import app.fresence.ui.rooms.CardEvent.FollowEnded
import app.fresence.ui.rooms.CardEvent.FollowStarted
import app.fresence.ui.rooms.CardEvent.ItemShown
import app.fresence.ui.rooms.CardEvent.PillDropped
import app.fresence.ui.rooms.CardEvent.PillOpened
import app.fresence.ui.rooms.CardEvent.PillPicked
import app.fresence.ui.rooms.CardEvent.RevealOpened
import app.fresence.ui.rooms.CardEvent.Toggle
import app.fresence.ui.rooms.CardEvent.ViewerClosed
import app.fresence.ui.rooms.CardPhase.Collapsed
import app.fresence.ui.rooms.CardPhase.Expanded
import app.fresence.ui.rooms.TilelessPhase.Idle
import app.fresence.ui.rooms.TilelessPhase.Picked
import app.fresence.ui.rooms.TilelessPhase.Viewing
import app.fresence.uikit.PhaseProperty
import fresence.content.v1.Photo
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonCardPhasePropertyTest {
    private val eventKinds: List<KClass<out CardEvent>> = listOf(
        Toggle::class,
        FollowStarted::class,
        FollowEnded::class,
        PillPicked::class,
        PillDropped::class,
        PillOpened::class,
        RevealOpened::class,
        ItemShown::class,
        ViewerClosed::class,
    )

    private fun id(random: Random): String = "p${random.nextInt(IDS)}"

    private fun item(random: Random): SeriesItem = id(random).let { SeriesItem.Shot(it, Photo(), "$it.jpg") }

    private fun event(kind: KClass<out CardEvent>, random: Random): CardEvent = when (kind) {
        Toggle::class -> Toggle(random.nextBoolean())
        FollowStarted::class -> FollowStarted(FollowKind.entries.random(random))
        FollowEnded::class -> FollowEnded(FollowKind.entries.random(random))
        PillPicked::class -> PillPicked(id(random))
        PillDropped::class -> PillDropped
        PillOpened::class -> PillOpened(item(random), Offset(random.nextInt(3).toFloat(), 0f))
        RevealOpened::class -> RevealOpened(item(random), Offset(random.nextInt(3).toFloat(), 0f))
        ItemShown::class -> ItemShown(id(random))
        else -> ViewerClosed
    }

    private fun phaseKey(phase: CardPhase): Any = Triple(phase.expanded, phase.tileless::class, phase.following)

    private fun violation(step: (CardPhase, CardEvent) -> CardPhase, before: CardPhase, event: CardEvent): String? {
        val after = step(before, event)
        val was = before.tileless
        val now = after.tileless
        val tilelessKept = now == was
        return when {
            event !is Toggle && after.expanded != before.expanded -> "$event flips expanded: $before to $after"
            event is Toggle && after.expanded != event.open -> "$event leaves expanded at ${after.expanded}"
            event !is FollowStarted && event !is FollowEnded && after.follows != before.follows -> "$event changes the follows: $before to $after"
            event is FollowStarted && after.follows != before.follows + event.kind -> "$event gives ${after.follows} from ${before.follows}"
            event is FollowEnded && after.follows != before.follows - event.kind -> "$event gives ${after.follows} from ${before.follows}"
            (event is Toggle || event is FollowStarted || event is FollowEnded) && !tilelessKept -> "$event touches the tileless phase: $before to $after"
            event is PillPicked && was is Viewing && !tilelessKept -> "a pill tap under an open viewer changes $before to $after"
            event is PillPicked && was !is Viewing && now != Picked(event.post, was.shown) -> "$event gives $now from $was"
            event is PillDropped && was is Picked && now != Idle(was.shown) -> "a dropped pill gives $now from $was"
            event is PillDropped && was !is Picked && !tilelessKept -> "a dropped pill changes $was to $now"
            event is PillOpened && now != Viewing(event.item, event.at, paged = true, shown = event.item.id) -> "$event gives $now"
            event is RevealOpened && now != Viewing(event.item, event.at, paged = false, shown = event.item.id) -> "$event gives $now"
            event is ItemShown && now.shown != event.id -> "$event leaves shown at ${now.shown}"
            event is ItemShown && (now.picked != was.picked || now.view != was.view || now::class != was::class) ->
                "$event changes more than the shown id: $was to $now"
            event is ViewerClosed && was is Viewing && now != Idle(was.shown) -> "closing the viewer gives $now from $was"
            event is ViewerClosed && was !is Viewing && !tilelessKept -> "closing with no viewer changes $was to $now"
            step(after, ViewerClosed).tileless.view != null -> "$after cannot close its viewer"
            CardPhase.initial(after.expanded).expanded != after.expanded -> "the saved $after restores to another expanded flag"
            else -> null
        }
    }

    private val property = PhaseProperty<CardPhase, CardEvent>(Collapsed(), eventKinds, ::event, ::phaseKey, ::violation)

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = property.hunt(CardPhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val tilelessKinds = listOf(Idle::class, Picked::class, Viewing::class)
        val every = listOf(true, false).flatMap { open -> tilelessKinds.flatMap { tileless -> eventKinds.map { Triple(open, tileless, it) } } }.toSet()
        val seen = visited.map { (key, kind) -> (key as Triple<*, *, *>).let { Triple(it.first, it.second, kind) } }.toSet()
        assertEquals(every, seen)
    }

    @Test
    fun aTableThatOpensAViewerOverAPickedPillAndKeepsThePickIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (phase.tileless is Picked && event is PillOpened) {
                Collapsed(Viewing(event.item, event.at, paged = false, shown = event.item.id), phase.follows)
            } else {
                phase.on(event)
            }
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    @Test
    fun aTableThatForgetsTheShownPostOnViewerCloseIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (phase.tileless is Viewing && event is ViewerClosed) Collapsed(Idle(), phase.follows) else phase.on(event)
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aTableWhereAFollowEndingClearsTheOtherFollowIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (event is FollowEnded) {
                Collapsed(phase.tileless, emptySet()).let {
                    if (phase.expanded) Expanded(phase.tileless, emptySet()) else it
                }
            } else {
                phase.on(event)
            }
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aTableWhereAToggleDropsTheViewerIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (event is Toggle &&
                phase.tileless is Viewing
            ) {
                Collapsed(Idle(phase.tileless.shown), phase.follows).let { if (event.open) Expanded(it.tileless, it.follows) else it }
            } else {
                phase.on(event)
            }
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aTableWhereAShownItemDropsThePickIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (phase.tileless is Picked && event is ItemShown) {
                (if (phase.expanded) Expanded(Idle(event.id), phase.follows) else Collapsed(Idle(event.id), phase.follows))
            } else {
                phase.on(event)
            }
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 4)
    }

    @Test
    fun aTableThatLetsAPillReplaceAnOpenViewerIsFound() {
        val broken = { phase: CardPhase, event: CardEvent ->
            if (phase.tileless is Viewing && event is PillPicked) {
                (
                    if (phase.expanded) {
                        Expanded(
                            Picked(event.post, phase.tileless.shown),
                            phase.follows,
                        )
                    } else {
                        Collapsed(Picked(event.post, phase.tileless.shown), phase.follows)
                    }
                    )
            } else {
                phase.on(event)
            }
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    private companion object {
        const val SEED = 31
        const val RUNS = 400
        const val RUN_LENGTH = 40
        const val IDS = 3
    }
}
