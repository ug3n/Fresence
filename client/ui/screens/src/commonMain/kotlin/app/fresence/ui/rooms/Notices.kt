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
import app.fresence.ui.resources.run_card_ready
import app.fresence.ui.resources.run_failed
import app.fresence.ui.resources.run_failed_where
import app.fresence.ui.resources.run_line_asked
import app.fresence.ui.resources.run_line_asked_where
import app.fresence.ui.resources.run_ready_where
import app.fresence.ui.resources.run_tile_broken
import app.fresence.ui.resources.run_tile_ready
import app.fresence.ui.resources.run_tile_unallowed
import app.fresence.ui.resources.sticker_arrived
import app.fresence.ui.resources.sticker_arrived_card
import app.fresence.ui.resources.sticker_arrived_room
import app.fresence.uikit.resources.loadString

// A notice the platform shows; one with a collapse key replaces the shown notice of the same key.
data class StickerNotice(
    val room: RoomId?,
    val title: String,
    val text: String,
    val collapseKey: String? = null,
    val picture: ImageBitmap? = null,
    val opens: NoticeOpens = NoticeOpens.NOTHING,
)

enum class NoticeOpens { NOTHING, CARD_EDITOR }

enum class RunEnding { TILE_READY, TILE_UNALLOWED, TILE_BROKEN, CARD_READY, FAILED }

/** An agent waits for the user to allow a tile's command. */
suspend fun lineNotice(): StickerNotice = StickerNotice(
    null,
    loadString(Res.string.run_line_asked),
    loadString(Res.string.run_line_asked_where),
    opens = NoticeOpens.CARD_EDITOR,
)

suspend fun runNotice(ending: RunEnding, agent: String): StickerNotice {
    val (title, text) = when (ending) {
        RunEnding.TILE_READY -> loadString(Res.string.run_tile_ready) to loadString(Res.string.run_ready_where)
        RunEnding.TILE_UNALLOWED -> loadString(Res.string.run_tile_unallowed) to loadString(Res.string.run_line_asked_where)
        RunEnding.TILE_BROKEN -> loadString(Res.string.run_tile_broken) to loadString(Res.string.run_ready_where)
        RunEnding.CARD_READY -> loadString(Res.string.run_card_ready) to loadString(Res.string.run_ready_where)
        RunEnding.FAILED -> loadString(Res.string.run_failed) to loadString(Res.string.run_failed_where, agent)
    }
    return StickerNotice(null, title, text, opens = NoticeOpens.CARD_EDITOR)
}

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
