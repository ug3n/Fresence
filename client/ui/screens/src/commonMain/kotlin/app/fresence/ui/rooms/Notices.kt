package app.fresence.ui.rooms

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.post_arrived_clip
import app.fresence.ui.resources.post_arrived_photo
import app.fresence.ui.resources.post_arrived_room
import app.fresence.ui.resources.sticker_arrived
import app.fresence.ui.resources.sticker_arrived_card
import app.fresence.ui.resources.sticker_arrived_room
import app.fresence.uikit.resources.loadString

// A notice the platform shows; one with a collapse key replaces the shown notice of the same key.
data class StickerNotice(val room: RoomId, val title: String, val text: String, val collapseKey: String? = null, val picture: ImageBitmap? = null)

suspend fun stickerNotice(model: AppModel, room: RoomId, author: AccountId): StickerNotice {
    val roomName = roomName(model, room)
    val text = roomName?.let { loadString(Res.string.sticker_arrived_room, it) } ?: loadString(Res.string.sticker_arrived_card)
    return StickerNotice(room, loadString(Res.string.sticker_arrived, memberName(model, room, author)), text)
}

data class PostNotice(val title: String, val text: String?)

suspend fun postNotice(model: AppModel, room: RoomId, item: MediaItem): PostNotice {
    val title = if (item.ref.kind == MediaKind.KIND_CLIP) Res.string.post_arrived_clip else Res.string.post_arrived_photo
    return PostNotice(loadString(title, memberName(model, room, item.owner)), roomName(model, room)?.let { loadString(Res.string.post_arrived_room, it) })
}

private suspend fun memberName(model: AppModel, room: RoomId, author: AccountId): String =
    model.cards[room]?.get(author)?.card?.name?.ifBlank { null } ?: loadString(Res.string.member_unnamed)

private fun roomName(model: AppModel, room: RoomId): String? = model.rooms.firstOrNull { it.id == room }?.name?.value?.ifBlank { null }
