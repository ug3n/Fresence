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
import app.fresence.ui.room.FabUpload
import app.fresence.ui.room.UploadRing
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import app.fresence.uikit.theme.Motion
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

private const val BATCH_UNANSWERED = 0.95f

internal val UploadStatus.Uploading.fraction: Float get() = (sent.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)

// A clip on its way from the editor: the first half of its line is the transcode, the second its upload.
data class ClipSending(val key: Any, val made: Float = 0f, val upload: UploadId? = null, val uploaded: Float = 0f, val failed: Boolean = false) {
    val progress: Float get() = if (upload == null) made / 2 else (1 + uploaded) / 2
}

enum class UploadOutcome { ARRIVED, FAILED }

data class BatchItem(val clip: Any? = null, val upload: UploadId? = null, val progress: Float = 0f, val outcome: UploadOutcome? = null) {
    val done: Boolean get() = outcome != null
}

data class UploadBatch(
    val items: List<BatchItem>,
    val total: Float = 0f,
    val totalAtChange: Float = 0f,
    val leftAtChange: Float = 0f,
    val checked: Boolean = false,
    val key: Any = Any(),
) {
    val drained: Boolean get() = items.all { it.done }
    val uploads: Set<UploadId> get() = items.mapNotNullTo(mutableSetOf()) { it.upload }

    val full: Boolean get() = total >= 1f
    val failed: Boolean get() = items.any { it.outcome == UploadOutcome.FAILED }

    fun filled(): UploadBatch = copy(total = 1f)

    fun checked(): UploadBatch = copy(checked = true)

    fun knows(row: OutboxRow): Boolean = items.any { it.upload == row.id }

    fun knows(clip: ClipSending): Boolean = items.any { it.clip === clip.key }
}

internal fun UploadBatch?.next(rows: List<OutboxRow>, clips: List<ClipSending>, posted: Set<UploadId>): UploadBatch? {
    // A full ring is over: what is taken after it starts its own.
    val closed = this != null && full &&
        (rows.any { it.phase !is OutboxPhase.Failed && !knows(it) } || clips.any { !knows(it) })
    val batch = takeUnless { closed }
    val old = batch?.items.orEmpty()
    val over = if (closed) this.uploads else emptySet()
    val items = old.withNew(rows, clips, over).mapNotNull { item ->
        val seen = item.seen(rows, clips, posted)
        seen?.takeUnless { it.done && old.none { before -> before.id == item.id } }
    }
    return if (items.isEmpty()) null else batch.advancedTo(items)
}

// A row listed before its clip learnt the upload is the clip's item.
private fun List<BatchItem>.withNew(rows: List<OutboxRow>, clips: List<ClipSending>, over: Set<UploadId>): List<BatchItem> {
    val known = filterNot { item -> item.clip == null && clips.any { it.upload == item.upload } }
    val clipsJoined = clips.filter { clip -> known.none { it.clip === clip.key } }.map { BatchItem(clip = it.key) }
    val named = (known + clipsJoined).map { item -> item.copy(upload = clips.firstOrNull { it.key === item.clip }?.upload ?: item.upload) }
    return named + rows.filter { row -> row.id !in over && named.none { it.upload == row.id } }.map { BatchItem(upload = it.id) }
}

private fun UploadBatch?.advancedTo(items: List<BatchItem>): UploadBatch {
    val batch = this
    val old = batch?.items.orEmpty()
    val left = items.fold(0f) { sum, item -> sum + (1 - item.progress) }
    val same = batch != null && items.map { it.id } == old.map { it.id }
    val from = if (same) batch.totalAtChange else batch?.total ?: 0f
    val of = if (batch == null) {
        items.size.toFloat()
    } else if (same) {
        batch.leftAtChange
    } else {
        left
    }
    val moved = if (of > 0) 1 - left / of else 1f
    val total = maxOf(batch?.total ?: 0f, from + maxOf(0f, BATCH_UNANSWERED - from) * moved)
    return UploadBatch(items, total, from, of, same && batch.checked, batch?.key ?: Any())
}

private val BatchItem.id: Any? get() = clip ?: upload

private fun hasFailed(row: OutboxRow?, clip: ClipSending?) = row?.phase is OutboxPhase.Failed || clip?.failed == true

private fun BatchItem.seen(rows: List<OutboxRow>, clips: List<ClipSending>, posted: Set<UploadId>): BatchItem? {
    if (outcome == UploadOutcome.ARRIVED) return this
    val row = rows.firstOrNull { it.id == upload }
    val cut = clips.firstOrNull { it.key === clip }
    if (hasFailed(row, cut)) return copy(outcome = UploadOutcome.FAILED)
    // A failed item stays failed once its row is gone; a row that is back is a retry.
    if (row == null && outcome == UploadOutcome.FAILED) return this
    if (row == null && upload != null && upload in posted) return copy(progress = 1f, outcome = UploadOutcome.ARRIVED)
    if (row == null && cut == null) return null
    val sent = (row?.phase as? OutboxPhase.Sending)?.progress ?: 0f
    val now = cut?.progress ?: if (clip != null) (1 + sent) / 2 else sent
    return copy(progress = maxOf(progress, now), outcome = null)
}

sealed interface OutboxEvent {
    class Posted(val sent: MediaEvent.Sent) : OutboxEvent

    class Failed(val job: ClipJob, val error: ClientError) : OutboxEvent
}

internal data class FabLanding(val arrival: ArrivalPhase.Flying?, val ringsIt: Boolean, val checksIt: Boolean)

data class OutboxUiState(
    val rows: List<OutboxRow> = emptyList(),
    val online: Boolean = true,
    val clips: List<ClipSending> = emptyList(),
    val events: List<OutboxEvent> = emptyList(),
    val batch: UploadBatch? = null,
    val endedFailed: Set<UploadId> = emptySet(),
) {
    val failed: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Failed }
    val sending: List<OutboxRow> get() = rows.filter { it.phase is OutboxPhase.Sending }
    val waiting: Boolean get() = rows.any { it.phase is OutboxPhase.Waiting }
    val underWay: Boolean get() = sending.isNotEmpty() || online && waiting || clips.any(::hasNoRow)
    val held: Boolean get() = !online && waiting
    val ringUp: Boolean get() = batch != null && (online || underWay)
    val ringUploads: Set<UploadId> get() = batch?.uploads.orEmpty()
    val ringSend: Any? get() = batch?.key
    val ringParts: Int get() = batch?.items?.size ?: 1
    val ringChecked: Boolean get() = ringUp && batch?.checked == true
    val sendingProgress: Float get() = batch?.total ?: 0f

    // The picture that lands on the button, and whether the ring round it is now that picture's.
    internal fun landingOn(post: PostUiState, clips: ClipRecorderState?): FabLanding {
        val covered = post.send is SendPhase.Closing || clips?.control?.gesture?.stage == ClipStage.SENT
        val arrival = (post.flow.post.arrival as? ArrivalPhase.Flying)?.takeUnless { covered }
        val upload = arrival?.sent?.upload
        val failed = batch?.failed == true || upload in endedFailed
        val ringsIt = arrival?.stage?.shown == true && batch?.drained != false && !failed
        return FabLanding(arrival, ringsIt, checksIt = ringChecked && upload in ringUploads)
    }

    internal fun fabUpload(arriving: Boolean): FabUpload = FabUpload(underWay || arriving, ringChecked)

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
    private val flow = MutableStateFlow(project(agent.model.value).batched())
    val uiState: StateFlow<OutboxUiState> = flow.asStateFlow()
    private val making = Mutex()

    internal val ring = UploadRing()

    val ui: OutboxUiState get() = flow.value

    init {
        work.launch {
            agent.model.map(::project).distinctUntilChanged().collect { now -> change { it.copy(rows = now.rows, online = now.online) } }
        }
        work.launch {
            flow.map { state -> state.batch?.takeIf { it.drained }?.items }.distinctUntilChanged().collect { drained ->
                if (drained == null || joined(drained, Motion.UPLOAD_DRAINED_MS)) return@collect
                if (drained.all { it.outcome == UploadOutcome.ARRIVED } && joinedBeforeCheck(drained)) return@collect
                drop()
            }
        }
    }

    private fun drop() = flow.update { state ->
        val over = state.batch?.takeIf { it.drained } ?: return@update state
        state.copy(batch = null, endedFailed = if (over.failed) over.uploads else emptySet())
    }

    private suspend fun joinedBeforeCheck(drained: List<BatchItem>): Boolean {
        close { it.filled() }
        if (joined(drained, Motion.UPLOAD_FILL_MS)) return true
        close { it.checked() }
        return joined(drained, Motion.UPLOAD_CHECK_MS)
    }

    private suspend fun joined(drained: List<BatchItem>, within: Long): Boolean =
        withTimeoutOrNull(within) { flow.first { it.batch?.items != drained } } != null

    fun sendClip(job: ClipJob) {
        val key = Any()
        change { it.copy(clips = it.clips + ClipSending(key)) }
        work.launch {
            try {
                attempt { make(job, key) }
                    .onSuccess { sent ->
                        move(key) { copy(upload = sent.upload) }
                        flow.value.batch?.let { ring.uploadsAs(sent.upload, it.key) }
                        flow.update { it.copy(events = it.events + OutboxEvent.Posted(sent)) }
                        agent.model.awaitPosted(sent.upload) { move(key) { copy(uploaded = it) } }
                    }
                    .onFailure { error ->
                        move(key) { copy(failed = true) }
                        flow.update { it.copy(events = it.events + OutboxEvent.Failed(job, error.asClientError())) }
                    }
            } finally {
                change { state -> state.copy(clips = state.clips.filter { it.key !== key }) }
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

    private fun move(key: Any, step: ClipSending.() -> ClipSending) {
        change { state -> state.copy(clips = state.clips.map { if (it.key === key) it.step() else it }) }
    }

    private fun close(step: (UploadBatch) -> UploadBatch) = flow.update { state -> state.copy(batch = state.batch?.let { if (it.drained) step(it) else it }) }

    private fun change(to: (OutboxUiState) -> OutboxUiState) = flow.update { to(it).batched() }

    private fun OutboxUiState.batched() = copy(batch = batch.next(rows, clips, agent.model.value.media.postIds.keys))

    private fun project(model: AppModel): OutboxUiState {
        val rows = model.media.uploads.map { upload ->
            val phase = when (val status = upload.status) {
                UploadStatus.Queued -> OutboxPhase.Waiting
                is UploadStatus.Uploading -> OutboxPhase.Sending(status.fraction)
                is UploadStatus.Failed -> OutboxPhase.Failed(status.error)
            }
            val rooms = model.rooms.filter { it.id in upload.rooms }.map { it.name.value }
            OutboxRow(upload.id, upload.kind, rooms, phase)
        }
        return OutboxUiState(rows, online = model.session is SessionState.Online)
    }
}
