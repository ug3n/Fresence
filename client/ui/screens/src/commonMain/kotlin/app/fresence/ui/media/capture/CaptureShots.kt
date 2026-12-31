package app.fresence.ui.media.capture

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaPosting
import app.fresence.model.MediaRef
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.connection.retryable
import app.fresence.ui.connection.roomGone
import app.fresence.ui.media.CATCH_UP
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.media.fraction
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.jvm.JvmInline
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

interface ShotSource {
    val kind: MediaKind

    suspend fun finish(): ClipResult<String>

    // True once the shot itself is in hand, false for a photo the camera could not take.
    suspend fun captured(): Boolean = true

    suspend fun delivered()

    suspend fun discard()
}

class ClipShot(private val clip: DetachedClip) : ShotSource {
    override val kind = Kind.KIND_CLIP

    override suspend fun finish() = clip.finish()

    override suspend fun delivered() = clip.delivered()

    override suspend fun discard() = clip.discard()
}

class PhotoShot(private val still: Deferred<StillShot?>, private val deleteFile: suspend (String) -> Unit) : ShotSource {
    override val kind = Kind.KIND_PHOTO

    override suspend fun finish() = still.await()?.let { ClipResult.Done(it.file) } ?: ClipResult.Empty

    override suspend fun captured() = still.await() != null

    override suspend fun delivered() = Unit

    override suspend fun discard() {
        still.await()?.let { deleteFile(it.file) }
    }
}

@JvmInline
value class ShotKey(val value: Long)

sealed interface ShotPhase {
    data object Finishing : ShotPhase

    data object Waiting : ShotPhase

    data class Sending(val progress: Float) : ShotPhase

    data class Failed(val error: ClientError) : ShotPhase

    data class Posted(val media: MediaId) : ShotPhase

    data object Editing : ShotPhase
}

@Immutable
data class CaptureShot(
    val key: ShotKey,
    val kind: MediaKind,
    val cover: ImageBitmap?,
    val rooms: Set<RoomId>,
    val takenAt: Instant,
    val phase: ShotPhase = ShotPhase.Finishing,
    val upload: UploadId? = null,
    val ofThisVisit: Boolean = true,
    val refusal: ClientError? = null,
    val file: String? = null,
    val edited: Boolean = false,
    val retryable: Boolean = false,
    val noPlace: Boolean = false,
    val retrying: Boolean = false,
    val captured: Boolean = true,
) {
    val retryWaits: Boolean get() = retryable && (noPlace || retrying)

    // Only the trimmed copy of an edited clip was posted and it is not kept, so there is nothing to edit again.
    val editable: Boolean get() = kind == Kind.KIND_CLIP && !edited
}

sealed interface StripItem {
    val id: Any
    val at: Instant
    val rooms: Set<RoomId>

    data class Shot(val shot: CaptureShot) : StripItem {
        override val id get() = shot.key
        override val at get() = shot.takenAt
        override val rooms get() = shot.rooms
    }

    data class Post(val ref: MediaRef, override val rooms: Set<RoomId>, override val at: Instant, val shot: ForgottenShot? = null) : StripItem {
        override val id: Any get() = shot?.key ?: ref.id
    }
}

@Immutable
data class ForgottenShot(val key: ShotKey, val cover: ImageBitmap?, val takenAt: Instant)

val StripItem.cover: ImageBitmap?
    get() = when (this) {
        is StripItem.Post -> shot?.cover
        is StripItem.Shot -> shot.cover
    }

val StripItem.media: MediaId?
    get() = when (this) {
        is StripItem.Post -> ref.id
        is StripItem.Shot -> (shot.phase as? ShotPhase.Posted)?.media
    }

@Immutable
data class CaptureShotsUi(val items: List<StripItem> = emptyList(), val count: Int = 0, val online: Boolean = true, val editing: ClipEditing? = null) {
    val full: Boolean get() = count >= MAX_POSTS

    // A photo with no viewfinder frame and no file is nothing to show yet. One with a frame shows at the tap, long before its file.
    fun onScreen(): CaptureShotsUi = copy(items = items.filterNot { it is StripItem.Shot && !it.shot.captured && it.shot.cover == null })
    val shots: List<CaptureShot> get() = items.mapNotNull { (it as? StripItem.Shot)?.shot }
    val undoable: CaptureShot? get() = (items.firstOrNull() as? StripItem.Shot)?.shot?.takeIf { it.ofThisVisit }
}

private data class Taken(
    val shots: List<CaptureShot> = emptyList(),
    val takenBack: Set<UploadId> = emptySet(),
    val forgotten: Map<UploadId, ForgottenShot> = emptyMap(),
    val removed: Set<String> = emptySet(),
    // Failed uploads being resent: they hold a place before the model says so.
    val retrying: Set<UploadId> = emptySet(),
    // Taken from the tap on Edit until the held post is released or replaced: one clip is edited at a time.
    val underEdit: ShotKey? = null,
    val editing: ClipEditing? = null,
) {
    fun freed(key: ShotKey) = copy(underEdit = underEdit.takeIf { it != key }, editing = editing?.takeIf { it.key != key })
}

private class Delivery(val source: ShotSource) {
    private var discarded = false

    suspend fun discard() {
        if (discarded) return
        discarded = true
        attempt { source.discard() }
    }

    var file: String? = null
    var upload: UploadId? = null
    var postedTo: Set<RoomId> = emptySet()
    var job: Job? = null
    val roomChanges = Mutex()
}

// Outlives the camera: a shot taken before the person left still gets sent.
class CaptureShots(private val agent: MediaPosting, private val clock: Clock) : UiViewModel() {
    private val deliveries = mutableMapOf<ShotKey, Delivery>()
    private val taken = MutableStateFlow(Taken())
    private val making = Mutex()
    private var lastKey = 0L

    var visit = 0
        private set

    val uiState: StateFlow<CaptureShotsUi> = combine(taken, agent.model, ::project)
        .stateIn(work, SharingStarted.Eagerly, project(taken.value, agent.model.value))

    val ui: CaptureShotsUi get() = uiState.value

    fun now(): Instant = clock.now()

    fun add(source: ShotSource, room: RoomId, cover: ImageBitmap?, visit: Int = this.visit, takenAt: Instant = now()): ShotKey {
        val key = ShotKey(++lastKey)
        deliveries[key] = Delivery(source)
        val shot = CaptureShot(key, source.kind, cover, setOf(room), takenAt, ofThisVisit = visit == this.visit, captured = false)
        taken.update { it.copy(shots = it.shots + shot) }
        start(key)
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            if (attempt { source.captured() }.getOrDefault(false)) change(key) { copy(captured = true) }
        }
        return key
    }

    fun cover(key: ShotKey, frame: ImageBitmap) = change(key) { copy(cover = frame) }

    fun retry(key: ShotKey) {
        val shot = project(taken.value, agent.model.value).shots.firstOrNull { it.key == key && it.retryable && !it.retryWaits } ?: return
        val upload = shot.upload ?: return start(key)
        taken.update { it.copy(retrying = it.retrying + upload) }
        work.launch {
            attempt { agent.retryUpload(upload) }
                .onSuccess { withTimeoutOrNull(CATCH_UP) { agent.model.first { phaseOf(it, upload) !is ShotPhase.Failed } } }
                .onFailure { error -> change(key) { copy(refusal = error.asClientError()) } }
            taken.update { it.copy(retrying = it.retrying - upload) }
        }
    }

    // The upload may be queued, half sent or already a post: which one is known only once the running step has ended.
    fun undo(key: ShotKey) {
        val undone = shot(key) ?: return
        val delivery = deliveries.getValue(key)
        taken.update { now ->
            now.freed(key).copy(shots = now.shots.filter { it.key != key }, takenBack = now.takenBack + setOfNotNull(undone.upload))
        }
        settle {
            delivery.job?.cancelAndJoin()
            val upload = delivery.upload
            if (upload == null) {
                deliveries -= key
                delivery.discard()
                return@settle
            }
            taken.update { it.copy(takenBack = it.takenBack + upload) }
            attempt { agent.takeBackUpload(upload) }
                .onSuccess {
                    deliveries -= key
                    delivery.discard()
                }
                .onFailure { error -> bringBack(undone.copy(upload = upload, refusal = error.asClientError()), upload) }
        }
    }

    // Takes the post back as undo does, but keeps the file and a held copy of the post for the editor.
    fun edit(key: ShotKey, maker: ClipMaker) {
        if (taken.value.underEdit != null) return
        if (shot(key)?.takeIf { it.editable && it.phase !is ShotPhase.Failed } == null) return
        taken.update { it.copy(underEdit = key) }
        settle {
            val queued = taken.map { now -> now.shots.firstOrNull { it.key == key } }
                .first { it == null || it.upload != null || it.phase is ShotPhase.Failed }
            val upload = queued?.upload
            if (upload != null && queued.phase !is ShotPhase.Failed && queued.ofThisVisit) hold(key, upload, maker)
            if (taken.value.editing?.key != key) free(key)
        }
    }

    // Sends the clip as it was, or as edited once Send was asked and could not be stored.
    fun keepEdit(): Boolean {
        val editing = taken.value.editing ?: return false
        if (editing.sendAsked) sendEdit() else closeEditor()?.let(::release)
        return true
    }

    fun sendEdit() {
        val editing = closeEditor() ?: return
        editing.sendAsked = true
        val cut = editing.editor.sent ?: return release(editing)
        leave(editing) { held ->
            agent.sendTrimmed(held, cut.start, cut.end, cut.muted)
            change(editing.key) { copy(file = null, edited = true) }
            deliveries[editing.key]?.discard()
        }
    }

    fun deleteEdit() {
        taken.value.editing?.let { undo(it.key) }
    }

    private suspend fun hold(key: ShotKey, sent: UploadId, maker: ClipMaker) {
        val delivery = deliveries[key] ?: return
        val file = delivery.file ?: return
        // The follower would forget the shot once its upload leaves the model.
        delivery.job?.cancelAndJoin()
        val shot = shot(key) ?: return
        val rooms = shot.rooms
        val prepared = attempt {
            val video = maker.open(file) ?: throw ClientError.Failed("clip_unreadable")
            video to agent.postHeld(LocalFile(file), shot.kind, rooms, lifeOf(shot.kind), notify = true)
        }.getOrElse { error ->
            change(key) { copy(refusal = error.asClientError()) }
            resume(key, sent)
            return
        }
        val (video, held) = prepared
        change(key) { copy(phase = ShotPhase.Editing, refusal = null) }
        taken.update { it.copy(takenBack = it.takenBack + sent) }
        val back = attempt { agent.takeBackUpload(sent) }
        if (shot(key) == null) {
            attempt { agent.cancelUpload(held) }
            return
        }
        back
            .onSuccess {
                delivery.upload = held
                delivery.postedTo = rooms
                change(key) { copy(upload = held) }
                val editing = ClipEditing(key, video, maker, shot(key)?.cover)
                if (shot(key)?.ofThisVisit == true) taken.update { it.copy(editing = editing) } else release(editing)
            }
            .onFailure { error ->
                attempt { agent.cancelUpload(held) }
                taken.update { it.copy(takenBack = it.takenBack - sent) }
                change(key) { copy(refusal = error.asClientError()) }
                resume(key, sent)
            }
    }

    private fun closeEditor(): ClipEditing? = taken.value.editing?.also { taken.update { it.copy(editing = null) } }

    private fun reopen(editing: ClipEditing, error: ClientError) {
        change(editing.key) { copy(phase = ShotPhase.Editing, refusal = error) }
        taken.update { it.copy(editing = editing) }
    }

    private fun release(editing: ClipEditing) = leave(editing) { agent.releaseUpload(it) }

    private fun leave(editing: ClipEditing, send: suspend (held: UploadId) -> Unit) {
        val key = editing.key
        val held = deliveries[key]?.upload ?: return
        change(key) { copy(phase = ShotPhase.Waiting, refusal = null) }
        settle {
            attempt { send(held) }
                .onSuccess {
                    free(key)
                    if (shot(key) != null) resume(key, held)
                }
                .onFailure { error -> reopen(editing, error.asClientError()) }
        }
    }

    private fun free(key: ShotKey) {
        taken.update { it.freed(key) }
        if (shot(key)?.isLeftToOthers == true) forget(key)
    }

    fun setRooms(key: ShotKey, rooms: Set<RoomId>) {
        if (rooms.isEmpty()) return
        change(key) { copy(rooms = rooms, refusal = null) }
        applyRooms(key)
    }

    // A shot refused after its upload was queued stays in the outbox, a clip that could not be finished is only here.
    fun endVisit() {
        visit++
        taken.update { now -> now.copy(shots = now.shots.map { it.copy(ofThisVisit = false) }) }
        keepEdit()
        taken.value.shots.filter { it.isLeftToOthers }.forEach { forget(it.key) }
    }

    fun hide(removed: Set<String>) = taken.update { it.copy(removed = removed) }

    private val CaptureShot.isLeftToOthers
        get() = !ofThisVisit && key != taken.value.underEdit && (phase is ShotPhase.Posted || phase is ShotPhase.Failed && upload != null)

    private fun shot(key: ShotKey) = taken.value.shots.firstOrNull { it.key == key }

    private fun change(key: ShotKey, edit: CaptureShot.() -> CaptureShot) {
        taken.update { now -> now.copy(shots = now.shots.map { if (it.key == key) it.edit() else it }) }
    }

    private fun start(key: ShotKey) {
        val delivery = deliveries[key] ?: return
        change(key) { copy(phase = ShotPhase.Finishing) }
        delivery.job = work.launch { submit(key, delivery)?.let { follow(key, it) } }
    }

    private suspend fun submit(key: ShotKey, delivery: Delivery): UploadId? = making.withLock {
        val file = delivery.file ?: finish(key, delivery) ?: return null
        delivery.file = file
        change(key) { copy(file = file) }
        currentCoroutineContext().ensureActive()
        // Cancelled inside post(), the upload would be queued with nobody left who knows its id.
        withContext(NonCancellable) { post(key, delivery, file) }
    }

    private suspend fun finish(key: ShotKey, delivery: Delivery): String? =
        when (val made = attempt { delivery.source.finish() }.getOrElse { ClipResult.Failed }) {
            is ClipResult.Done -> made.value
            ClipResult.Failed -> {
                change(key) { copy(phase = ShotPhase.Failed(ClientError.Failed("clip_unfinished"))) }
                null
            }
            ClipResult.Empty -> {
                forget(key)
                null
            }
        }

    private suspend fun post(key: ShotKey, delivery: Delivery, file: String): UploadId? {
        val shot = shot(key) ?: return null
        return attempt { agent.post(LocalFile(file), shot.kind, shot.rooms, lifeOf(shot.kind), notify = true) }
            .onSuccess { upload ->
                delivery.postedTo = shot.rooms
                delivery.upload = upload
                change(key) { copy(phase = ShotPhase.Waiting, upload = upload) }
                attempt { delivery.source.delivered() }
            }
            .onFailure { error -> change(key) { copy(phase = ShotPhase.Failed(error.asClientError())) } }
            .getOrNull()
    }

    private fun lifeOf(kind: MediaKind): Duration = lifetimeOf(agent.model.value.me?.content?.settings, kind).duration

    private fun resume(key: ShotKey, upload: UploadId) {
        deliveries[key]?.job = work.launch { follow(key, upload) }
    }

    // The model lags the return of post(),and an upload may leave it a moment before its post is there.
    private suspend fun follow(key: ShotKey, upload: UploadId) {
        agent.model.map { phaseOf(it, upload) }.distinctUntilChanged().collectLatest { phase ->
            if (phase == null) {
                withTimeoutOrNull(CATCH_UP) { agent.model.first { phaseOf(it, upload) != null } } ?: forget(key)
                return@collectLatest
            }
            change(key) { copy(phase = phase) }
            if (phase is ShotPhase.Posted) applyRooms(key)
            if (shot(key)?.isLeftToOthers == true) forget(key)
        }
    }

    private fun applyRooms(key: ShotKey) {
        val delivery = deliveries[key] ?: return
        val shot = shot(key) ?: return
        val media = (shot.phase as? ShotPhase.Posted)?.media ?: return
        if (shot.rooms == delivery.postedTo) return
        settle {
            delivery.roomChanges.withLock {
                val wanted = shot(key)?.rooms ?: shot.rooms
                if (wanted == delivery.postedTo) return@withLock
                attempt { agent.setMediaRooms(media, wanted) }
                    .onSuccess { delivery.postedTo = wanted }
                    .onFailure { error -> change(key) { copy(rooms = delivery.postedTo, refusal = error.asClientError()) } }
            }
        }
    }

    private fun forget(key: ShotKey) {
        val delivery = deliveries.remove(key)
        val shot = shot(key)
        val upload = shot?.upload
        val model = agent.model.value
        val live = model.media.items.values.flatMapTo(mutableSetOf()) { items -> items.map { it.ref.id } }
        taken.update { now ->
            // A post may land well after its shot is forgotten, so the newest entries stay with no post in sight.
            val known = if (upload == null) now.forgotten else now.forgotten + (upload to ForgottenShot(key, shot.cover, shot.takenAt))
            val recent = known.keys.toList().takeLast(MAX_POSTS)
            now.freed(key).copy(
                shots = now.shots.filter { it.key != key },
                forgotten = known.filterKeys { it in recent || model.media.postIds[it] in live },
            )
        }
        delivery?.job?.cancel()
        delivery?.let { settle { it.discard() } }
    }

    private fun bringBack(shot: CaptureShot, upload: UploadId) {
        taken.update { now -> now.copy(shots = (now.shots + shot).sortedBy { it.key.value }, takenBack = now.takenBack - upload) }
        resume(shot.key, upload)
    }

    // The answer to a tap outlives the camera and the room it was given in.
    private fun settle(answer: suspend () -> Unit) {
        work.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { answer() } }
    }
}

private fun postOf(model: AppModel, upload: UploadId): MediaId? =
    model.media.postIds[upload]?.takeIf { post -> model.media.items.values.any { items -> items.any { it.ref.id == post } } }

private fun phaseOf(model: AppModel, upload: UploadId): ShotPhase? {
    postOf(model, upload)?.let { return ShotPhase.Posted(it) }
    return when (val status = model.media.uploads.firstOrNull { it.id == upload }?.status) {
        UploadStatus.Queued -> ShotPhase.Waiting
        is UploadStatus.Uploading -> ShotPhase.Sending(status.fraction)
        is UploadStatus.Failed -> ShotPhase.Failed(status.error)
        null -> null
    }
}

// A shot with no upload is posted again to the rooms it has now, a queued one is resent to the rooms the queue holds.
private fun CaptureShot.canRetry(model: AppModel): Boolean {
    val error = (phase as? ShotPhase.Failed)?.error ?: return false
    if (upload != null) return error.retryable
    return !error.roomGone || rooms.all { room -> model.rooms.any { it.id == room } }
}

private fun project(taken: Taken, model: AppModel): CaptureShotsUi {
    val me = model.me?.account
    val live = model.media.items
        .flatMap { (room, items) -> items.filter { it.owner == me }.map { room to it } }
        .groupBy { (_, item) -> item.ref.id }
    val shown = taken.shots.mapNotNull { shot -> shot.upload?.let(model.media.postIds::get) }
    val leaving = taken.takenBack.mapNotNull(model.media.postIds::get)
    val forgotten = taken.forgotten.entries.mapNotNull { (upload, shot) -> model.media.postIds[upload]?.let { it to shot } }.toMap()
    val posts = (live - shown.toSet() - leaving.toSet()).values.map { entries ->
        val item = entries.first().second
        val shot = forgotten[item.ref.id]
        StripItem.Post(item.ref, entries.mapTo(mutableSetOf()) { it.first }, shot?.takenAt ?: item.postedAt ?: item.expiresAt, shot)
    }
    val underWay = model.media.uploads.count { (it.status !is UploadStatus.Failed || it.id in taken.retrying) && model.media.postIds[it.id] !in live }
    val notInModelYet = taken.shots.count { shot ->
        val upload = shot.upload
        val counted = upload != null && (model.media.uploads.any { it.id == upload } || model.media.postIds[upload] in live)
        !counted && (shot.phase == ShotPhase.Finishing || shot.phase == ShotPhase.Waiting || shot.phase == ShotPhase.Editing)
    }
    val removed = live.keys.filterTo(mutableSetOf()) { it.bytes.hex() in taken.removed }
    val count = live.size - removed.size + underWay + notInModelYet
    // A failed shot is not counted, so sending it again takes a place.
    val shots = taken.shots.asReversed()
        .filter { shot -> (shot.phase as? ShotPhase.Posted)?.let { it.media in live } ?: true }
        .map { StripItem.Shot(it.copy(retryable = it.canRetry(model), noPlace = count >= MAX_POSTS, retrying = it.upload in taken.retrying)) }
    return CaptureShotsUi(
        items = (shots + posts).filterNot { it.media in removed }.sortedByDescending { it.at },
        count = count,
        online = model.session is SessionState.Online,
        editing = taken.editing,
    )
}
