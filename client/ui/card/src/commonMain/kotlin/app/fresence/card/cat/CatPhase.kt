package app.fresence.card.cat

internal sealed interface CatPhase {
    data object Away : CatPhase

    data class Acting(val scene: CatScene, val beat: CatBeat, val since: Int = 0, val taps: Int = 0, val seat: Int = 0) : CatPhase

    data class Leaving(val beat: CatBeat, val since: Int, val seat: Int) : CatPhase
}

internal sealed interface CatEvent {
    data object Tapped : CatEvent

    data class BeatOver(val nextSeatFree: Boolean) : CatEvent

    data object NoLongerFits : CatEvent

    data object Disturbed : CatEvent

    data object Gone : CatEvent
}

internal fun CatPhase.on(event: CatEvent, now: Int): CatPhase = when (this) {
    CatPhase.Away -> this
    is CatPhase.Leaving -> if (event == CatEvent.Gone) CatPhase.Away else this
    is CatPhase.Acting -> when (event) {
        CatEvent.Tapped -> tapped(now)
        is CatEvent.BeatOver -> followed(event.nextSeatFree, now)
        CatEvent.NoLongerFits -> if (goingDown) this else playing(beat.leave(), now)
        CatEvent.Disturbed -> CatPhase.Leaving(beat, now, seat)
        CatEvent.Gone -> CatPhase.Away
    }
}

internal val CatPhase.Acting.goingDown: Boolean get() = beat.id !in scene.beats

private fun CatPhase.Acting.playing(next: CatBeat, now: Int) = copy(beat = next, since = now)

private fun CatPhase.Acting.tapped(now: Int): CatPhase {
    if (goingDown) return this
    val counted = copy(taps = taps + 1)
    return scene.answer(beat, counted.taps)?.let { counted.playing(it, now) } ?: counted
}

private fun CatPhase.Acting.followed(nextSeatFree: Boolean, now: Int): CatPhase = when (val then = beat.then) {
    is CatStep.To -> playing(scene.beats.getValue(then.beat), now)
    is CatStep.ToNextSeat -> if (nextSeatFree) playing(scene.beats.getValue(then.beat), now).copy(seat = seat + 1) else CatPhase.Away
    CatStep.Leave -> playing(beat.leave(), now)
    CatStep.Gone -> CatPhase.Away
}
