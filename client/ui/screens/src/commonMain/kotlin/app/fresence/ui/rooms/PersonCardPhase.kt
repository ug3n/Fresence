package app.fresence.ui.rooms

import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.geometry.Offset
import app.fresence.card.tile.SeriesItem

enum class FollowKind { EXPAND, STICKER }

sealed interface TilelessPhase {
    val shown: String?
    val picked: String? get() = null
    val view: SeriesItem? get() = null

    data class Idle(override val shown: String? = null) : TilelessPhase

    data class Picked(val post: String, override val shown: String?) : TilelessPhase {
        override val picked: String get() = post
    }

    data class Viewing(val item: SeriesItem, val at: Offset?, val paged: Boolean, override val shown: String) : TilelessPhase {
        override val view: SeriesItem get() = item
    }
}

sealed interface CardPhase {
    val tileless: TilelessPhase
    val follows: Set<FollowKind>

    val expanded: Boolean get() = this is Expanded
    val following: Boolean get() = follows.isNotEmpty()

    data class Collapsed(override val tileless: TilelessPhase = TilelessPhase.Idle(), override val follows: Set<FollowKind> = emptySet()) : CardPhase

    data class Expanded(override val tileless: TilelessPhase = TilelessPhase.Idle(), override val follows: Set<FollowKind> = emptySet()) : CardPhase

    companion object {
        fun initial(expanded: Boolean): CardPhase = if (expanded) Expanded() else Collapsed()

        val Saver: Saver<CardPhase, Boolean> = Saver(save = { it.expanded }, restore = ::initial)
    }
}

sealed interface CardEvent {
    data class Toggle(val open: Boolean) : CardEvent

    data class FollowStarted(val kind: FollowKind) : CardEvent

    data class FollowEnded(val kind: FollowKind) : CardEvent

    data class PillPicked(val post: String) : CardEvent

    data object PillDropped : CardEvent

    data class PillOpened(val item: SeriesItem, val at: Offset) : CardEvent

    data class RevealOpened(val item: SeriesItem, val at: Offset) : CardEvent

    data class ItemShown(val id: String) : CardEvent

    data object ViewerClosed : CardEvent
}

private fun CardPhase.with(tileless: TilelessPhase = this.tileless, follows: Set<FollowKind> = this.follows, expanded: Boolean = this.expanded): CardPhase =
    if (expanded) CardPhase.Expanded(tileless, follows) else CardPhase.Collapsed(tileless, follows)

fun CardPhase.on(event: CardEvent): CardPhase = when (event) {
    is CardEvent.Toggle -> with(expanded = event.open)
    is CardEvent.FollowStarted -> with(follows = follows + event.kind)
    is CardEvent.FollowEnded -> with(follows = follows - event.kind)
    is CardEvent.PillPicked -> if (tileless is TilelessPhase.Viewing) this else with(tileless = TilelessPhase.Picked(event.post, tileless.shown))
    CardEvent.PillDropped -> if (tileless is TilelessPhase.Picked) with(tileless = TilelessPhase.Idle(tileless.shown)) else this
    is CardEvent.PillOpened -> with(tileless = TilelessPhase.Viewing(event.item, event.at, paged = true, shown = event.item.id))
    is CardEvent.RevealOpened -> with(tileless = TilelessPhase.Viewing(event.item, event.at, paged = false, shown = event.item.id))
    is CardEvent.ItemShown -> with(tileless = tileless.shownAs(event.id))
    CardEvent.ViewerClosed -> if (tileless is TilelessPhase.Viewing) with(tileless = TilelessPhase.Idle(tileless.shown)) else this
}

private fun TilelessPhase.shownAs(id: String): TilelessPhase = when (this) {
    is TilelessPhase.Idle -> copy(shown = id)
    is TilelessPhase.Picked -> copy(shown = id)
    is TilelessPhase.Viewing -> copy(shown = id)
}
