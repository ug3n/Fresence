package app.fresence.ui.media

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.tile.ClipPost
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.SendChoice
import kotlin.time.Instant

sealed interface MediaEvent {
    data object PickFailed : MediaEvent

    // Not a data class: the effect that shows an event is keyed by it, an equal second refusal would stay unconsumed.
    class Refused(val answer: ClipAnswer) : MediaEvent

    class SendFailed(val error: ClientError) : MediaEvent

    class DeleteFailed(val media: MediaId, val error: ClientError) : MediaEvent

    data class Sent(val media: PendingMedia, val rooms: List<RoomChoice>, val notify: Boolean, val upload: UploadId, val cover: ImageBitmap? = null) :
        MediaEvent
}

// A post by this account, one row for the media however many rooms show it.
data class PostRow(
    val media: MediaId,
    val ref: MediaRef,
    val rooms: List<RoomChoice>,
    val postedAt: Instant?,
    val expiresAt: Instant,
    val notified: Boolean,
    val awaitsSpace: Boolean,
    val clip: ClipPost? = null,
) {
    val kind: MediaKind get() = ref.kind
}

enum class PostAct { NOTIFY, DELETE, ROOMS }

data class PostFailure(val act: PostAct, val error: ClientError, val rooms: Set<RoomId> = emptySet())

data class PendingMedia(val file: LocalFile, val kind: MediaKind)

data class LastRoom(val media: MediaId, val room: RoomChoice)

// targets: the rooms a new post may go to, chosen: the ones it goes to. count includes uploads still on their way.
data class PostUiState(
    val posts: List<PostRow> = emptyList(),
    override val targets: List<RoomChoice> = emptyList(),
    override val chosen: Set<RoomId> = emptySet(),
    val count: Int = 0,
    val screen: PostScreen = PostScreen(),
    val events: List<MediaEvent> = emptyList(),
    val session: Int = 0,
    override val notify: Boolean = false,
    val changingRooms: Map<MediaId, Set<RoomId>> = emptyMap(),
    val failures: Map<MediaId, PostFailure> = emptyMap(),
    val flow: PostFlow = PostFlow(),
    val sentCut: VideoFile? = null,
    val removal: Removal? = null,
    val removed: Set<String> = emptySet(),
) : SendChoice {
    val committed: Boolean get() = submitting || (sentCut != null && flow.post.cutting === sentCut) || (send as? SendPhase.Open)?.committed == true
    val postsOpen: Boolean get() = screen.page.inPosts
    val menuUncovered: Boolean get() = flow.post.menuOpen && screen.viewer == null
    val askingDelete: MediaId? get() = screen.detail?.takeIf { it.asking }?.media
    val lastRoom: LastRoom? get() = screen.lastRoom?.request
    val viewing: MediaId? get() = screen.viewer?.takeUnless { it.onCard }?.media
    val deleteAfterViewer: MediaId? get() = screen.pendingDelete
    val viewingSeries: Set<MediaId> get() = screen.viewer?.series.orEmpty()
    val send: SendPhase get() = flow.send
    val pending: PendingMedia? get() = send.pending
    val preparing: MediaKind? get() = (send as? SendPhase.Preparing)?.kind
    val submitting: Boolean get() = send is SendPhase.Submitting
    val full: Boolean get() = count >= MAX_POSTS
    val canCapture: Boolean get() = !full && targets.any { it.ready } && !submitting
    override val canPost: Boolean get() = canCapture && chosen.isNotEmpty() && preparing == null
    val sheet: PostRow? get() = screen.detail?.let { shown -> posts.firstOrNull { it.media == shown.media } }

    fun friendsNotified(row: PostRow): Boolean = row.notified && !row.awaitsSpace && failures[row.media]?.act != PostAct.NOTIFY
}
