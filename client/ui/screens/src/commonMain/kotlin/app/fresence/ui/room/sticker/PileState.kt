package app.fresence.ui.room.sticker

import okio.ByteString

data class TornNote(val id: ByteString, val answered: Boolean = false, val airborne: Boolean = true)

data class Tears(val notes: List<TornNote> = emptyList(), val sequencing: Boolean = false) {
    val settled: Boolean get() = !sequencing && notes.all { it.answered }

    val flying: List<ByteString> get() = notes.filter { it.airborne }.map { it.id }

    fun isTorn(id: ByteString) = notes.any { it.id == id }
}

sealed interface PileState {
    val tears: Tears
    val interactive: Boolean get() = this is Open
    val settled: Boolean get() = tears.settled
    val scattered: Boolean get() = false

    data class Open(override val tears: Tears = Tears(), override val scattered: Boolean = false) : PileState

    data class Closing(override val tears: Tears, val attempt: Int = 0) : PileState

    data class Closed(override val tears: Tears = Tears()) : PileState {
        override val settled: Boolean get() = true
    }
}

sealed interface PileEvent {
    data class TearStarted(val id: ByteString) : PileEvent

    data class TearAnswered(val id: ByteString, val ok: Boolean) : PileEvent

    data class TearFaded(val id: ByteString) : PileEvent

    data object TearSequenced : PileEvent

    sealed interface OfOpen : PileEvent

    data object Scattered : OfOpen

    data object Gathered : OfOpen

    data object Dismissed : OfOpen

    data object FadeInterrupted : PileEvent

    data object FadeArrived : PileEvent
}

fun PileState.on(event: PileEvent): PileState = when (event) {
    is PileEvent.TearStarted -> if (interactive && !scattered) withTears(tears.started(event.id)) else this
    is PileEvent.TearAnswered -> withTears(tears.answered(event.id, event.ok))
    is PileEvent.TearFaded -> withTears(tears.changed(event.id) { it.copy(airborne = false) })
    PileEvent.TearSequenced -> withTears(tears.copy(sequencing = false))
    is PileEvent.OfOpen -> if (this is PileState.Open) onOpen(event) else this
    PileEvent.FadeInterrupted -> if (this is PileState.Closing) copy(attempt = attempt + 1) else this
    PileEvent.FadeArrived -> if (this is PileState.Closing) PileState.Closed(tears) else this
}

private fun PileState.Open.onOpen(event: PileEvent.OfOpen): PileState = when (event) {
    PileEvent.Scattered -> if (tears.sequencing) this else copy(scattered = true)
    PileEvent.Gathered -> copy(scattered = false)
    PileEvent.Dismissed -> PileState.Closing(tears)
}

private fun Tears.started(id: ByteString) = Tears(notes.filterNot { it.id == id } + TornNote(id), sequencing = true)

private fun Tears.answered(id: ByteString, ok: Boolean) = if (ok) changed(id) { it.copy(answered = true) } else copy(notes = notes.filterNot { it.id == id })

private fun Tears.changed(id: ByteString, change: (TornNote) -> TornNote) = copy(notes = notes.map { if (it.id == id) change(it) else it })

private fun PileState.withTears(tears: Tears): PileState = when (this) {
    is PileState.Open -> copy(tears = tears)
    is PileState.Closing -> copy(tears = tears)
    is PileState.Closed -> copy(tears = tears)
}
