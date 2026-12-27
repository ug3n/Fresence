package app.fresence.ui.media

import androidx.compose.runtime.Immutable
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.rooms.CardViewer
import okio.ByteString.Companion.decodeHex

@Immutable
data class PostScreen(val page: PostPage = PostPage.Menu, val cover: PostCover = PostCover.None) {
    val detail: PostPage.Detail? get() = page as? PostPage.Detail
    val lastRoom: PostCover.LastRoomAsked? get() = cover as? PostCover.LastRoomAsked
    val viewer: PostCover.Viewer? get() = cover as? PostCover.Viewer ?: lastRoom?.over
    val pendingDelete: MediaId? get() = cover.pendingDelete
}

@Immutable
sealed interface PostPage {
    val inPosts: Boolean

    data object Menu : PostPage {
        override val inPosts = false
    }

    data object Posts : PostPage {
        override val inPosts = true
    }

    data class Detail(val media: MediaId, override val inPosts: Boolean, val asking: Boolean = false) : PostPage
}

@Immutable
sealed interface PostCover {
    data object None : PostCover

    data class LastRoomAsked(val request: LastRoom, val over: Viewer? = null) : PostCover

    data class Viewer(val media: MediaId, val series: Set<MediaId>, val deletes: MediaId? = null, val onCard: Boolean = false) : PostCover
}

internal sealed interface ScreenEvent {
    sealed interface Page : ScreenEvent

    sealed interface Cover : ScreenEvent

    data object PostsOpened : Page

    data object PostsClosed : Page

    data class PostOpened(val media: MediaId) : Page

    data object PostClosed : Page

    data class DeleteAsked(val media: MediaId) : Page

    data object PostKept : Page

    data object DeleteFailed : Page

    data class LastRoomAsked(val request: LastRoom) : Cover

    data object LastRoomClosed : Cover

    data class Viewed(val media: MediaId, val series: Set<MediaId>, val onCard: Boolean = false) : Cover

    data class DeleteLeftForClose(val media: MediaId) : Cover

    data object ViewerClosed : Cover

    data class Listed(val posts: List<PostRow>, val room: RoomId) : Cover
}

internal fun List<PostRow>.seriesOf(opened: MediaId, room: RoomId): Set<MediaId> =
    filter { row -> row.media == opened || row.rooms.any { it.id == room } }.mapTo(mutableSetOf()) { it.media }

internal fun PostCover.Viewer.showsOnly(media: MediaId, posts: List<PostRow>, card: CardViewer?): Boolean {
    val shown = card?.takeIf { onCard }?.shown?.invoke()?.mapTo(mutableSetOf()) { MediaId(it.decodeHex()) } ?: series
    return posts.singleOrNull { it.media in shown }?.media == media
}

internal fun PostScreen.on(event: ScreenEvent): PostScreen = when (event) {
    is ScreenEvent.Page -> copy(page = page.on(event))
    is ScreenEvent.Cover -> copy(cover = cover.on(event))
}

private fun PostPage.on(event: ScreenEvent.Page): PostPage = when (event) {
    ScreenEvent.PostsOpened -> PostPage.Posts
    ScreenEvent.PostsClosed -> PostPage.Menu
    is ScreenEvent.PostOpened -> PostPage.Detail(event.media, inPosts)
    ScreenEvent.PostClosed -> closed()
    is ScreenEvent.DeleteAsked -> if (this is PostPage.Detail && media == event.media) copy(asking = true) else this
    ScreenEvent.PostKept -> if (this is PostPage.Detail) copy(asking = false) else this
    ScreenEvent.DeleteFailed -> if (this is PostPage.Detail) copy(inPosts = true) else PostPage.Posts
}

private fun PostPage.closed(): PostPage = when (this) {
    PostPage.Menu, PostPage.Posts -> this
    is PostPage.Detail -> if (inPosts) PostPage.Posts else PostPage.Menu
}

private fun PostCover.on(event: ScreenEvent.Cover): PostCover = when (event) {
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

internal fun PostScreen.shownOver(posts: List<PostRow>, deleting: Set<MediaId>): PostScreen {
    fun posted(media: MediaId) = posts.any { it.media == media }
    val shownPage = detail?.let {
        when {
            !posted(it.media) -> it.closed()
            it.media in deleting -> it.copy(asking = false)
            else -> it
        }
    } ?: page
    val shownCover = when (cover) {
        PostCover.None -> cover

        is PostCover.LastRoomAsked -> cover.takeIf {
            posts.any { row -> row.media == cover.request.media && row.rooms.singleOrNull()?.id == cover.request.room.id }
        } ?: cover.over?.takeIf { it.series.any(::posted) }

        is PostCover.Viewer -> cover.takeIf { it.series.any(::posted) }
    }
    return PostScreen(shownPage, shownCover ?: PostCover.None)
}
