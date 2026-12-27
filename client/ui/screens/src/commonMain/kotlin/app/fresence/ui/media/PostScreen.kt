package app.fresence.ui.media

import androidx.compose.runtime.Immutable
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.rooms.CardViewer
import okio.ByteString.Companion.decodeHex

@Immutable
data class PostScreen(val cover: PostCover = PostCover.None) {
    val lastRoom: PostCover.LastRoomAsked? get() = cover as? PostCover.LastRoomAsked
    val viewer: PostCover.Viewer? get() = cover as? PostCover.Viewer ?: lastRoom?.over
    val pendingDelete: MediaId? get() = cover.pendingDelete
}

@Immutable
sealed interface PostCover {
    data object None : PostCover

    data class LastRoomAsked(val request: LastRoom, val over: Viewer? = null) : PostCover

    data class Viewer(val media: MediaId, val series: Set<MediaId>, val deletes: MediaId? = null, val onCard: Boolean = false) : PostCover
}

internal sealed interface ScreenEvent {
    data class LastRoomAsked(val request: LastRoom) : ScreenEvent

    data object LastRoomClosed : ScreenEvent

    data class Viewed(val media: MediaId, val series: Set<MediaId>, val onCard: Boolean = false) : ScreenEvent

    data class DeleteLeftForClose(val media: MediaId) : ScreenEvent

    data object ViewerClosed : ScreenEvent

    data class Listed(val posts: List<PostRow>, val room: RoomId) : ScreenEvent
}

internal fun List<PostRow>.seriesOf(opened: MediaId, room: RoomId): Set<MediaId> =
    filter { row -> row.media == opened || row.rooms.any { it.id == room } }.mapTo(mutableSetOf()) { it.media }

internal fun PostCover.Viewer.showsOnly(media: MediaId, posts: List<PostRow>, card: CardViewer?): Boolean {
    val shown = card?.takeIf { onCard }?.shown?.invoke()?.mapTo(mutableSetOf()) { MediaId(it.decodeHex()) } ?: series
    return posts.singleOrNull { it.media in shown }?.media == media
}

internal fun PostScreen.on(event: ScreenEvent): PostScreen = copy(cover = cover.on(event))

private fun PostCover.on(event: ScreenEvent): PostCover = when (event) {
    is ScreenEvent.LastRoomAsked -> raised(PostCover.LastRoomAsked(event.request, over = this as? PostCover.Viewer))
    ScreenEvent.LastRoomClosed -> if (this is PostCover.LastRoomAsked) over ?: PostCover.None else this
    is ScreenEvent.Viewed -> raised(PostCover.Viewer(event.media, event.series, onCard = event.onCard))
    is ScreenEvent.DeleteLeftForClose -> if (this is PostCover.Viewer) copy(deletes = event.media) else this
    ScreenEvent.ViewerClosed -> if (this is PostCover.Viewer || (this as? PostCover.LastRoomAsked)?.over != null) PostCover.None else this
    is ScreenEvent.Listed -> listed(event)
}

private fun PostCover.listed(event: ScreenEvent.Listed): PostCover = when (this) {
    PostCover.None -> this
    is PostCover.LastRoomAsked -> copy(over = over?.listed(event) as? PostCover.Viewer)
    is PostCover.Viewer -> listed(event)
}

private fun PostCover.Viewer.listed(event: ScreenEvent.Listed): PostCover {
    val grown = series + event.posts.seriesOf(media, event.room)
    val deleted = deletes != null && event.posts.none { it.media == deletes }
    return if (deleted || event.posts.none { it.media in grown }) PostCover.None else copy(series = grown)
}

private val PostCover.pendingDelete: MediaId? get() = (this as? PostCover.Viewer)?.deletes

// A viewer that waits to delete its post is not replaced before it has closed.
private fun PostCover.raised(next: PostCover) = if (pendingDelete != null) this else next

internal fun PostScreen.shownOver(posts: List<PostRow>): PostScreen {
    fun posted(media: MediaId) = posts.any { it.media == media }
    val shownCover = when (cover) {
        PostCover.None -> cover

        is PostCover.LastRoomAsked -> cover.takeIf {
            posts.any { row -> row.media == cover.request.media && row.rooms.singleOrNull()?.id == cover.request.room.id }
        } ?: cover.over?.takeIf { it.series.any(::posted) }

        is PostCover.Viewer -> cover.takeIf { it.series.any(::posted) }
    }
    return PostScreen(shownCover ?: PostCover.None)
}
