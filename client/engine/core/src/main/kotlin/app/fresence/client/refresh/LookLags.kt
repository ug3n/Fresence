package app.fresence.client.refresh

import app.fresence.client.runtime.ServerClock
import app.fresence.model.CardKey
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.scene.LookLag
import app.fresence.model.scene.LookValues
import app.fresence.model.scene.holdsLook
import app.fresence.model.scene.lookLag
import fresence.content.v1.Card
import fresence.content.v1.Element
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

internal class HeldCard(val card: Card, val elements: Map<DeviceId, Map<ElementId, Element>>)

/** Which looks have differed for too long from the readings beside them, judged here once for every viewer. */
internal class LookLags<K>(private val clock: ServerClock) {
    private val lags = MutableStateFlow<Map<K, LookLag>>(emptyMap())

    /** Emits when [behind] can answer differently for the same cards. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val due: Flow<Unit> = lags.map { byCard -> byCard.values.mapNotNull { it.nextAt }.minOrNull() }
        .distinctUntilChanged()
        .transformLatest { next ->
            if (next != null) {
                clock.awaitPast(next)
                emit(Unit)
            }
        }
        .onStart { emit(Unit) }

    fun behind(cards: Map<K, HeldCard>): Map<K, Set<LookValues>> {
        val now = clock.now()
        val before = lags.value
        val next = cards.filterValues { it.card.holdsLook(it.elements) }
            .mapValues { (key, held) -> lookLag(before[key], held.card, held.elements, now) }
        lags.value = next
        return next.mapValues { (_, lag) -> lag.behind(now) }
    }
}

internal fun LookLags<CardKey>.mark(cards: CardsByRoom): CardsByRoom {
    val held = cards.flatMap { (room, byAccount) ->
        byAccount.map { (account, card) -> CardKey(room, account) to HeldCard(card.card, card.elements) }
    }
    val behind = behind(held.toMap())
    if (behind.isEmpty()) return cards
    return cards.mapValues { (room, byAccount) ->
        byAccount.mapValues { (account, card) -> behind[CardKey(room, account)]?.let { card.copy(behind = it) } ?: card }
    }
}
