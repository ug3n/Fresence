package app.fresence.ui.rooms

import app.fresence.model.AppModel
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.post_arrived_clip
import app.fresence.ui.resources.post_arrived_photo
import app.fresence.ui.resources.post_arrived_room
import app.fresence.uikit.resources.loadString

data class PostNotice(val title: String, val text: String?)

suspend fun postNotice(model: AppModel, room: RoomId, item: MediaItem): PostNotice {
    val name = model.cards[room]?.get(item.owner)?.card?.name?.ifBlank { null } ?: loadString(Res.string.member_unnamed)
    val title = loadString(if (item.ref.kind == MediaKind.KIND_CLIP) Res.string.post_arrived_clip else Res.string.post_arrived_photo, name)
    val roomName = model.rooms.firstOrNull { it.id == room }?.name?.value?.ifBlank { null }
    return PostNotice(title, roomName?.let { loadString(Res.string.post_arrived_room, it) })
}
