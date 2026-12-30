package app.fresence.ui.media

import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.tile.ClipPost
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaPosting
import app.fresence.model.MediaRef
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.room.SendChoice
import okio.ByteString
import kotlin.time.Duration
import kotlin.time.Instant

sealed interface MediaEvent {
    data object PickFailed : MediaEvent

    // Not a data class: the effect that shows an event is keyed by it, an equal second refusal would stay unconsumed.
    class Refused(val answer: ClipAnswer) : MediaEvent

    class SendFailed(val error: ClientError) : MediaEvent

    class DeleteFailed(val media: MediaId, val error: ClientError) : MediaEvent

    // flown: the picture already sits on the post button, carried there by the send step or the take.
    data class Sent(val media: PendingMedia, val rooms: List<RoomChoice>, val upload: UploadId, val cover: ImageBitmap? = null, val flown: Boolean = true) :
        MediaEvent
}

class PostOrder(val rooms: Set<RoomId>, val names: List<RoomChoice>, val ttl: Duration)

internal suspend fun MediaPosting.send(
    order: PostOrder,
    media: PendingMedia,
    cover: ImageBitmap?,
    flown: Boolean = true,
    quiet: Boolean = false,
): MediaEvent.Sent {
    val upload = post(media.file, media.kind, order.rooms, order.ttl, notify = !quiet)
    return MediaEvent.Sent(media, order.names, upload, cover, flown)
}

// A post by this account, one row for the media however many rooms show it.
data class PostRow(
    val media: MediaId,
    val ref: MediaRef,
    val rooms: List<RoomChoice>,
    val postedAt: Instant?,
    val expiresAt: Instant,
    val awaitsSpace: Boolean,
    val clip: ClipPost? = null,
    val photoThumbhash: ByteString = ByteString.EMPTY,
) {
    val kind: MediaKind get() = ref.kind
}

enum class PostAct { DELETE, ROOMS }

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
    val overLayers: Boolean = false,
    val changingRooms: Map<MediaId, Set<RoomId>> = emptyMap(),
    val failures: Map<MediaId, PostFailure> = emptyMap(),
    val flow: PostFlow = PostFlow(),
    val removal: Removal? = null,
    val quickSend: QuickSend? = null,
    val removed: Set<String> = emptySet(),
    val reading: Boolean = false,
) : SendChoice {
    val stepUp: Boolean get() = reading || send != SendPhase.Idle || flow.post.cutting != null
    val lastRoom: LastRoom? get() = screen.lastRoom?.request
    val viewing: MediaId? get() = screen.viewer?.takeUnless { it.onCard }?.media
    val deleteAfterViewer: MediaId? get() = screen.pendingDelete
    val viewingSeries: Set<MediaId> get() = screen.viewer?.series.orEmpty()
    val send: SendPhase get() = flow.send
    val pending: PendingMedia? get() = send.pending
    val preparing: MediaKind? get() = (send as? SendPhase.Preparing)?.kind
    val submitting: Boolean get() = send is SendPhase.Submitting
    val full: Boolean get() = count >= MAX_POSTS
    val blocked: Boolean get() = full || targets.none { it.ready }
    val canCapture: Boolean get() = !blocked && !submitting
    override val canPost: Boolean get() = canCapture && chosen.isNotEmpty() && preparing == null
}
