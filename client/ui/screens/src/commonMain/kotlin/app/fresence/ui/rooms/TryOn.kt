package app.fresence.ui.rooms

import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.DeviceView
import app.fresence.model.PersonCardView
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.model.onCard
import app.fresence.model.resolveCard
import app.fresence.ui.Packs
import app.fresence.ui.builtinSources
import app.fresence.ui.model.ownShown
import app.fresence.ui.onboarding.starterSets
import app.fresence.ui.onboarding.tryOnLayouts
import app.fresence.uikit.attempt
import fresence.content.v1.Layout
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

internal val TryOnSettle = 400.milliseconds

// pages: the own card in each ready set; page: the one the main card holds, or is about to.
data class TryOnUi(val pages: List<PersonCardView>, val page: Int)

internal data class TryOnInput(val layouts: List<Layout> = emptyList(), val picked: Layout? = null)

private fun AppModel.thisDevice(): DeviceView? = me?.let { me -> me.devices.firstOrNull { it.id == me.device } }

internal class TryOnChoice(private val agent: Agent) {
    private val state = MutableStateFlow(TryOnInput())
    val input: StateFlow<TryOnInput> = state.asStateFlow()

    fun pick(page: Int) = state.update { it.copy(picked = it.layouts.getOrNull(page) ?: it.picked) }

    suspend fun load() {
        agent.model.mapNotNull { model -> model.thisDevice()?.takeIf { !model.config.samples_gone } }.distinctUntilChanged().collectLatest { device ->
            val starter = starterSets(Packs, device.kind.builtinSources()).firstOrNull()
            state.value = TryOnInput(starter?.let { tryOnLayouts(it, device.id) }.orEmpty())
        }
    }

    @OptIn(FlowPreview::class)
    suspend fun save(failed: (Throwable) -> Unit) {
        state.map { it.picked }.distinctUntilChanged().debounce(TryOnSettle).filterNotNull().collect { wanted ->
            if (agent.model.value.me?.content?.main_card?.layout != wanted) {
                attempt { agent.editAccount(null) { content -> content.copy(main_card = content.main_card?.copy(layout = wanted)) } }.onFailure(failed)
            }
            state.update { if (it.picked == wanted) it.copy(picked = null) else it }
        }
    }
}

internal fun tryOnUi(model: AppModel, room: RoomId, input: TryOnInput, now: Instant): TryOnUi? {
    val me = model.me ?: return null
    val card = cardFor(me.content, room).onCard()
    if (card.layout != me.content.main_card?.layout) return null
    val page = input.layouts.indexOf(input.picked ?: card.layout)
    if (page < 0) return null
    val devices = me.devices.map { it.id }.toSet()
    val shown = ownShown(model, room)
    return TryOnUi(input.layouts.map { resolveCard(card.copy(layout = it), devices, shown.elements, now, behind = shown.behind) }, page)
}
