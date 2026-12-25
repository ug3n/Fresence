package app.fresence.client.refresh

import app.fresence.model.CardKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

// Background: the app is closed or the phone is in a pocket, nothing is refreshed. Foreground: the app is open and only
// the cards in `cards` count. Tray: the desktop app is minimised, every card of every room counts.
enum class RefreshHost { Background, Foreground, Tray }

data class RefreshSight(val host: RefreshHost, val cards: Set<CardKey>)

// What the UI layer tells the refresh scheduler: which cards are on screen and in which mode the app runs.
class RefreshView {
    private val mutable = MutableStateFlow(RefreshSight(RefreshHost.Background, emptySet()))

    val state: StateFlow<RefreshSight> get() = mutable

    fun setHost(host: RefreshHost) = mutable.update { it.copy(host = host) }

    fun setCards(cards: Set<CardKey>) = mutable.update { it.copy(cards = cards) }
}
