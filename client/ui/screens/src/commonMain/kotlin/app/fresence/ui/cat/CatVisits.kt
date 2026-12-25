package app.fresence.ui.cat

import app.fresence.card.cat.CatPace
import app.fresence.card.cat.CatReason
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.local.v1.CatVisit
import fresence.local.v1.RoomCat
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val Memory = 24.hours
private const val VISITS_A_DAY = 4
private const val CHANGE_CHANCE = 1f / 3

private fun CatVisit.ago(now: Instant): Duration? = at?.let { now - it.toInstant() }?.takeIf { it >= Duration.ZERO && it < Memory }

private fun RoomCat.remembered(now: Instant): List<CatVisit> = visits.filter { it.ago(now) != null }

internal fun RoomCat.lets(reason: CatReason, now: Instant, pace: CatPace = CatPace.Rare): Boolean {
    val rests = visits.mapNotNull { it.ago(now) }
    return !off && rests.size < VISITS_A_DAY && rests.all { it >= pace.rest(reason) }
}

internal fun RoomCat.lastScene(now: Instant): String? = remembered(now).lastOrNull()?.scene

internal fun RoomCat.visited(scene: String, now: Instant): RoomCat = copy(visits = remembered(now) + CatVisit(at = now.toWire(), scene = scene))

internal fun Random.answersChange(): Boolean = nextFloat() < CHANGE_CHANCE
