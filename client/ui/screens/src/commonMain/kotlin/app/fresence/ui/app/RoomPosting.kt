package app.fresence.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.media.ClipRecorderState
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.media.PostLine
import app.fresence.ui.media.PostState
import app.fresence.ui.media.capture.CaptureCameraState
import app.fresence.ui.media.capture.CaptureRoom
import app.fresence.ui.media.capture.CaptureShots
import app.fresence.ui.model.PersonUi
import app.fresence.ui.platform.Platform
import app.fresence.ui.rooms.RoomPosts
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.viewmodel.viewModelOf

@Composable
internal fun rememberRoomPosting(
    graph: AppGraph,
    platform: Platform,
    rooms: RoomsState,
    post: PostState?,
    posts: PostLine,
    connection: ConnectionPanelHost,
    computer: Boolean,
): RoomPosts? {
    val outbox = viewModelOf<OutboxState>(graph.outbox)
    val clips = platform.clipRecorder?.takeIf { computer }?.let { recorder -> viewModelOf<ClipRecorderState>(graph.clips(recorder), recorder) }
    val capturing = platform.clipRecorder.takeUnless { computer }
    val capture = capturing?.let { viewModelOf<CaptureCameraState>(graph.capture(it), it) }
    val shots = capturing?.let { viewModelOf<CaptureShots>(graph.captureShots) }
    val records = clips != null || capture != null
    if (post == null || !records && post.photoSources.isEmpty() && platform.mediaPicker == null && posts.head == null) return null
    return RoomPosts(post) {
        val owner = rooms.roomState(post.room).uiState.collectAsStateWithLifecycle().value
            ?.cards?.firstOrNull { it is PersonUi && it.me } as? PersonUi
        CaptureRoom(capture, shots, post, platform) { camera ->
            PostLayer(
                post,
                outbox,
                clips,
                platform,
                desktop = computer,
                posts = posts,
                owner = owner,
                connection = connection,
                camera = camera,
            )
        }
    }
}
