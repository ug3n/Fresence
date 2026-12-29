package app.fresence.ui.media

import app.fresence.card.tile.clipFirstFrame
import app.fresence.media.ClipDecoder
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.MediaPosting
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.UploadRing
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

sealed interface OutboxPhase {
    data object Waiting : OutboxPhase
    data class Sending(val progress: Float) : OutboxPhase
    data class Failed(val error: ClientError) : OutboxPhase
}

data class OutboxRow(val id: UploadId, val kind: MediaKind, val rooms: List<String>, val phase: OutboxPhase)

class ClipJob(val video: VideoFile, val cut: ClipCut, val maker: ClipMaker, val decoder: ClipDecoder?, val order: PostOrder)

internal val UploadStatus.Uploading.fraction: Float get() = (sent.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)

// A clip on its way from the editor: the first half of its line is the transcode, the second its upload.
data class ClipSending(val key: Any, val made: Float = 0f, val upload: UploadId? = null, val uploaded: Float = 0f) {
    val progress: Float get() = if (upload == null) made / 2 else (1 + uploaded) / 2
}

sealed interface OutboxEvent {
    class Posted(val sent: MediaEvent.Sent) : OutboxEvent

    class Failed(val job: ClipJob, val error: ClientError) : OutboxEvent
}

data class OutboxUiState(
    val rows: List<OutboxRow> = emptyList(),
    val online: Boolean = true,
    val clips: List<ClipSending> = emptyList(),
    val events: List<OutboxEvent> = emptyList(),
) {
    val failed: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Failed }
    val sending: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Sending }
    val waiting: Boolean get() = rows.any { it.phase is OutboxPhase.Waiting }
    val underWay: Boolean get() = sending.isNotEmpty() || online && waiting || clips.any(::hasNoRow)
    val held: Boolean get() = !online && waiting
    private val ringClip: ClipSending? get() = clips.firstOrNull { online || hasNoRow(it) }
    private val ringRow: OutboxRow? get() = sending.firstOrNull() ?: rows.firstOrNull { it.phase is OutboxPhase.Waiting }
    val ringUpload: UploadId? get() = ringClip.let { if (it != null) it.upload else ringRow?.id }
    val ringSend: Any? get() = ringClip?.key ?: ringRow?.id
    val sendingProgress: Float
        get() = ringClip?.progress
            ?: sending.map { (it.phase as OutboxPhase.Sending).progress }.takeIf { it.isNotEmpty() }?.average()?.toFloat()
            ?: 0f

    private fun hasNoRow(clip: ClipSending) = rows.none { it.id == clip.upload }
}

// True once the post of this upload is listed, false if its row fails or leaves without one.
internal suspend fun Flow<AppModel>.awaitPosted(upload: UploadId, progress: (Float) -> Unit): Boolean {
    val rowOf = { model: AppModel -> model.media.uploads.firstOrNull { it.id == upload } }
    val landed = { model: AppModel ->
        val post = model.media.postIds[upload]
        post != null && model.media.items.values.any { items -> items.any { it.ref.id == post } }
    }
    // The model lags the return of post(): neither the row nor the post says nothing yet.
    withTimeoutOrNull(CATCH_UP) { first { rowOf(it) != null || landed(it) } } ?: return false
    val left = onEach { model -> (rowOf(model)?.status as? UploadStatus.Uploading)?.let { progress(it.fraction) } }
        .first { landed(it) || rowOf(it).let { row -> row == null || row.status is UploadStatus.Failed } }
    return landed(left) || rowOf(left) == null && withTimeoutOrNull(CATCH_UP) { first(landed) } != null
}

// Uploads of the account that the server does not have yet, for the post button's mark and the posts tile badge. Retry
// and cancel are in the connection panel. A clip sent from the editor is made here: the room that asked may be left.
class OutboxState(private val agent: MediaPosting) : UiViewModel() {
    private val flow = MutableStateFlow(project(agent.model.value))
    val uiState: StateFlow<OutboxUiState> = flow.asStateFlow()
    private val making = Mutex()

    internal val ring = UploadRing()

    val ui: OutboxUiState get() = flow.value

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { now -> flow.update { it.copy(rows = now.rows, online = now.online) } }
        }
    }

    fun sendClip(job: ClipJob) {
        val key = Any()
        flow.update { it.copy(clips = it.clips + ClipSending(key)) }
        work.launch {
            try {
                attempt { make(job, key) }
                    .onSuccess { sent ->
                        move(key) { copy(upload = sent.upload) }
                        ring.uploadsAs(sent.upload, key)
                        flow.update { it.copy(events = it.events + OutboxEvent.Posted(sent)) }
                        agent.model.awaitPosted(sent.upload) { move(key) { copy(uploaded = it) } }
                    }
                    .onFailure { error -> flow.update { it.copy(events = it.events + OutboxEvent.Failed(job, error.asClientError())) } }
            } finally {
                flow.update { state -> state.copy(clips = state.clips.filter { it.key !== key }) }
            }
        }
    }

    fun consumed(event: OutboxEvent) = flow.update { it.copy(events = it.events - event) }

    // The clip file lives only inside `use`, so its cover is read there.
    private suspend fun make(job: ClipJob, key: Any): MediaEvent.Sent = making.withLock {
        job.maker.make(job.video, job.cut, { made -> move(key) { copy(made = made) } }) { clip ->
            val cover = attempt { clipFirstFrame(clip, decoder = job.decoder) }.getOrNull()
            agent.send(job.order, PendingMedia(LocalFile(clip), Kind.KIND_CLIP), cover, flown = false)
        }
    }

    private fun move(key: Any, change: ClipSending.() -> ClipSending) {
        flow.update { state -> state.copy(clips = state.clips.map { if (it.key === key) it.change() else it }) }
    }

    private fun project(model: AppModel): OutboxUiState {
        val rows = model.media.uploads.map { upload ->
            val phase = when (val status = upload.status) {
                UploadStatus.Queued -> OutboxPhase.Waiting
                is UploadStatus.Uploading -> OutboxPhase.Sending(status.fraction)
                is UploadStatus.Failed -> OutboxPhase.Failed(status.error)
            }
            OutboxRow(upload.id, upload.kind, model.rooms.filter { it.id in upload.rooms }.map { it.name.value }, phase)
        }
        return OutboxUiState(rows, online = model.session is SessionState.Online)
    }
}
