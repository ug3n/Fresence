package app.fresence.client.tiles.drawings

import app.fresence.client.store.packedArt
import app.fresence.client.tiles.nextDayStart
import app.fresence.client.tiles.zoneMinutes
import app.fresence.model.factsAt
import app.fresence.model.fits
import app.fresence.model.scene.sceneDiff
import app.fresence.protocol.TILE_ART_MAX_PACKED_BYTES
import app.fresence.protocol.TILE_MOMENTS_MAX
import fresence.content.v1.FactSet
import fresence.content.v1.FactValue
import fresence.content.v1.ScenePatch
import fresence.content.v1.SceneStep
import fresence.content.v1.TileArt
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val HORIZON = 48.hours

// Raw deflate makes an art that does not shrink longer by a few bytes a block.
private const val DEFLATE_MARGIN = 64

internal data class Moment(val at: Instant, val nextDay: Instant, val zoneMinutes: Int, val stale: Set<String>)

internal data class Timeline(val art: TileArt, val starts: List<Instant>, val until: Instant)

/**
 * The drawing at `now`, server time, and at the moments ahead that one object holds. `ends` has the end of validity of each
 * input, [Instant.DISTANT_PAST] for one never read. `draw` gives one art per size, always in the same order. Null when
 * there is no drawing at `now` to send.
 */
internal suspend fun timeline(
    now: Instant,
    zone: TimeZone,
    ends: Map<String, Instant>,
    changes: suspend (Moment) -> List<Instant>,
    dayStarts: Int = 0,
    draw: suspend (Moment) -> List<TileArt>?,
): Timeline? {
    fun momentAt(at: Instant) = Moment(at, nextDayStart(at, zone, dayStarts), zoneMinutes(at, zone), ends.filterValues { it <= at }.keys)
    val midnights = generateSequence(nextDayStart(now, zone, dayStarts)) { nextDayStart(it, zone, dayStarts) }.take(3).toList()
    val horizon = ends.values.maxOrNull()?.coerceIn(now, now + HORIZON) ?: midnights.last()
    fun Instant.isAhead(of: Instant) = this > of && if (ends.isEmpty()) this < horizon else this <= horizon

    var moment = momentAt(now)
    var art = draw(moment)?.let(::merged)?.takeIf { it.sendable(starts = 1) } ?: return null
    val starts = mutableListOf(now)
    val ahead = (if (ends.isEmpty()) midnights else ends.values).filter { it.isAhead(now) }.toMutableSet()
    while (true) {
        ahead += changes(moment).filter { it.isAhead(moment.at) }
        val next = ahead.minOrNull() ?: return Timeline(art, starts, horizon)
        ahead -= next
        if (starts.size == TILE_MOMENTS_MAX) return Timeline(art, starts, next)
        moment = momentAt(next)
        art = draw(moment)?.let { art.then(it) }?.takeIf { it.sendable(starts.size + 1) } ?: return Timeline(art, starts, next)
        starts += next
    }
}

/** One moment more. The pools only grow at their end, so the places the drawing already names stand. */
private fun TileArt.then(arts: List<TileArt>): TileArt? {
    val joined = merged(listOf(this) + arts)
    val longer = joined.sizes.take(sizes.size).zip(joined.sizes.drop(sizes.size)) { first, next ->
        val patch = sceneDiff(checkNotNull(first.scene), checkNotNull(next.scene)) ?: return null
        first.copy(later = first.later + patch.step())
    }
    val values = arts.firstOrNull { it.facts.isNotEmpty() }?.fact_sets?.single()?.values ?: List(facts.size) { FactValue() }
    val said = if (values == factsAt(fact_sets.lastIndex)) FactSet() else FactSet(values)
    return joined.copy(sizes = longer, facts = facts, fact_sets = if (facts.isEmpty()) emptyList() else fact_sets + said)
}

private fun ScenePatch.step() = SceneStep(plate = plate, removed = removed, nodes = nodes, tap = tap, back = back)

private fun TileArt.sendable(starts: Int): Boolean =
    if (TileArt.ADAPTER.encodedSize(this) <= TILE_ART_MAX_PACKED_BYTES - DEFLATE_MARGIN) fits(starts) else packedArt(this, starts) != null
