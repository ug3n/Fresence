package app.fresence.ui.settings

import app.fresence.model.AppModel
import app.fresence.model.Avatar
import app.fresence.model.ModelSource
import app.fresence.model.avatarIn
import app.fresence.model.scene.CanvasSlot
import app.fresence.ui.model.Names
import app.fresence.ui.viewmodel.UiViewModel
import fresence.content.v1.TileArt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.time.Clock

data class WidgetRoom(val id: String, val title: String)

data class WidgetFriend(val id: String, val name: String, val avatar: Avatar? = null)

data class WidgetTargets(val rooms: List<WidgetRoom>, val friends: List<WidgetFriend>, val tiles: List<HomeTile> = emptyList())

data class WidgetsUiState(val targets: WidgetTargets)

class WidgetsState(agent: ModelSource, private val clock: Clock, canvases: StateFlow<Map<CanvasSlot, TileArt>> = MutableStateFlow(emptyMap())) :
    UiViewModel() {
    private val flow = MutableStateFlow(WidgetsUiState(project(agent.model.value, canvases.value)))
    val uiState: StateFlow<WidgetsUiState> = flow.asStateFlow()
    val targets: WidgetTargets get() = flow.value.targets

    init {
        work.launch {
            combine(agent.model, canvases, ::project).distinctUntilChanged().collect { flow.value = WidgetsUiState(it) }
        }
    }

    private fun project(model: AppModel, canvases: Map<CanvasSlot, TileArt>): WidgetTargets {
        val me = model.me?.account
        val joined = model.rooms.filterNot { it.joining }
        val friends = joined.flatMap { room ->
            val names = Names(model, room.id)
            room.members.filter { it.account != me && !it.gone }.map { member ->
                val card = model.cards[room.id]?.get(member.account)?.takeUnless { it.sealed }?.card
                WidgetFriend(member.account.bytes.hex(), names[member.account].orEmpty(), card?.let { model.avatarIn(room.id, member.account) })
            }
        }.distinctBy { it.id }
        return WidgetTargets(
            rooms = joined.map { WidgetRoom(it.id.bytes.hex(), it.name.value) },
            friends = friends,
            tiles = model.homeTiles(clock.now(), canvases),
        )
    }
}
