package app.fresence.ui.media

import androidx.compose.runtime.Immutable
import app.fresence.model.MediaId

@Immutable
data class PostScreen(val page: PostPage = PostPage.Menu, val cover: PostCover = PostCover.None) {
    val detail: PostPage.Detail? get() = page as? PostPage.Detail
    val viewer: PostCover.Viewer? get() = cover as? PostCover.Viewer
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

    data class LastRoomAsked(val request: LastRoom) : PostCover

    data class Viewer(val media: MediaId, val deletesOnClose: Boolean = false, val onCard: Boolean = false) : PostCover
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

    data class Viewed(val media: MediaId, val onCard: Boolean = false) : Cover

    data object DeleteLeftForClose : Cover

    data object ViewerClosed : Cover

    data class Listed(val posts: Set<MediaId>) : Cover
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
    is ScreenEvent.LastRoomAsked -> raised(PostCover.LastRoomAsked(event.request))
    ScreenEvent.LastRoomClosed -> if (this is PostCover.LastRoomAsked) PostCover.None else this
    is ScreenEvent.Viewed -> raised(PostCover.Viewer(event.media, onCard = event.onCard))
    ScreenEvent.DeleteLeftForClose -> if (this is PostCover.Viewer) copy(deletesOnClose = true) else this
    ScreenEvent.ViewerClosed -> if (this is PostCover.Viewer) PostCover.None else this
    is ScreenEvent.Listed -> if (pendingDelete?.let { it !in event.posts } == true) PostCover.None else this
}

private val PostCover.pendingDelete: MediaId? get() = (this as? PostCover.Viewer)?.takeIf { it.deletesOnClose }?.media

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
        }

        is PostCover.Viewer -> cover.takeIf { posted(it.media) }
    }
    return PostScreen(shownPage, shownCover ?: PostCover.None)
}
