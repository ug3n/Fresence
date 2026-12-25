package app.fresence.card.tile

import app.fresence.card.tile.TileEvent.Back
import app.fresence.card.tile.TileEvent.Close
import app.fresence.card.tile.TileEvent.ItemShown
import app.fresence.card.tile.TileEvent.Lingered
import app.fresence.card.tile.TileEvent.Reveal
import app.fresence.card.tile.TileEvent.Tap
import app.fresence.card.tile.TileEvent.TileGone
import app.fresence.card.tile.TileEvent.ViewerClosed
import app.fresence.card.tile.TilePhase.Closed
import app.fresence.card.tile.TilePhase.Viewing
import app.fresence.uikit.PhaseProperty
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TilePhasePropertyTest {
    private val eventKinds: List<KClass<out TileEvent>> = listOf(
        Tap::class,
        Reveal::class,
        ItemShown::class,
        Back::class,
        Close::class,
        Lingered::class,
        TileGone::class,
        ViewerClosed::class,
    )

    private fun tile(random: Random) = TILES.random(random)

    private fun item(random: Random) = ITEMS.random(random)

    private fun event(kind: KClass<out TileEvent>, random: Random): TileEvent = when (kind) {
        Tap::class -> Tap(tile(random), item(random))
        Reveal::class -> Reveal(tile(random), item(random))
        ItemShown::class -> ItemShown(item(random))
        Back::class -> Back
        Close::class -> Close
        Lingered::class -> Lingered
        TileGone::class -> TileGone
        else -> ViewerClosed
    }

    private fun violation(step: (TilePhase, TileEvent) -> TilePhase, before: TilePhase, event: TileEvent): String? {
        val after = step(before, event)
        return when {
            before is Closed && event is Tap && after != Viewing(event.tile, event.item) -> "$event on a closed grid gives $after"
            before is Closed && event is Reveal && after != Viewing(event.tile, event.item) -> "$event on a closed grid gives $after"
            before is Closed && event !is Tap && event !is Reveal && after != before -> "$event opens a closed grid: $after"
            before is Viewing && event is ItemShown && after != Viewing(before.tile, event.item) -> "$event gives $after from $before"
            before is Viewing && event is Reveal && event.tile == before.tile && after != Viewing(before.tile, event.item) -> "$event gives $after from $before"
            before is Viewing && event is Reveal && event.tile != before.tile && after != before -> "$event of another tile moves $before to $after"
            before is Viewing && (event is TileGone || event is ViewerClosed) && after != Closed -> "$event leaves $after open"
            before is Viewing && (event is Tap || event is Back || event is Close || event is Lingered) && after != before ->
                "$event changes the phase $before to $after"
            before is Viewing && after is Viewing && after.tile != before.tile -> "$event moves the viewed tile from ${before.tile} to ${after.tile}"
            else -> null
        }
    }

    private val property = PhaseProperty<TilePhase, TileEvent>(Closed, eventKinds, ::event, { phase: TilePhase -> phase::class }, ::violation)

    @Test
    fun seededRunsOfEventsKeepEveryPhaseInvariantAndVisitEveryEdge() {
        val visited = mutableSetOf<Pair<Any, KClass<*>>>()
        val found = property.hunt(TilePhase::on, SEED, RUNS, RUN_LENGTH, visited)
        assertNull(found, found?.toString())
        val every: Set<Pair<Any, KClass<*>>> = listOf(Closed::class, Viewing::class).flatMap { phase -> eventKinds.map { phase to it } }.toSet()
        assertEquals(every, visited)
    }

    @Test
    fun aTableThatLetsATapSwitchTheViewedTileIsFound() {
        val broken = { phase: TilePhase, event: TileEvent ->
            if (phase is Viewing && event is Tap) Viewing(event.tile, event.item) else phase.on(event)
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    @Test
    fun aTableThatLetsARevealOfAnotherTileHijackTheViewerIsFound() {
        val broken = { phase: TilePhase, event: TileEvent ->
            if (phase is Viewing && event is Reveal) Viewing(event.tile, event.item) else phase.on(event)
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    @Test
    fun aTableWhereBackClosesTheGridBeforeTheViewerDoesIsFound() {
        val broken = { phase: TilePhase, event: TileEvent -> if (phase is Viewing && event is Back) Closed else phase.on(event) }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    @Test
    fun aTableThatKeepsTheGridOpenWhenItsTileIsGoneIsFound() {
        val broken = { phase: TilePhase, event: TileEvent -> if (event is TileGone) phase else phase.on(event) }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 3)
    }

    @Test
    fun aTableThatOpensAClosedGridOnAPagedItemIsFound() {
        val broken = { phase: TilePhase, event: TileEvent ->
            if (phase is Closed && event is ItemShown) Viewing("p", event.item) else phase.on(event)
        }
        assertTrue(checkNotNull(property.hunt(broken, SEED, RUNS, RUN_LENGTH)).events.size <= 2)
    }

    private companion object {
        const val SEED = 31
        const val RUNS = 400
        const val RUN_LENGTH = 40
        val TILES = listOf("p", "q")
        val ITEMS = listOf("a", "b", "c")
    }
}
