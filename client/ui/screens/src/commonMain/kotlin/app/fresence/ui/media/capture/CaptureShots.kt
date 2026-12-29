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
import app.fresence.ui.media.CATCH_UP
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.media.fraction
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.DetachedClip
import app.fresence.ui.platform.StillShot
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.attempt
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineStart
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
import kotlin.time.Instant

interface ShotSource {
    val kind: MediaKind

    suspend fun finish(): ClipResult<String>

    suspend fun delivered()

    suspend fun discard()
}

class ClipShot(private val clip: DetachedClip) : ShotSource {
    override val kind = Kind.KIND_CLIP

    override suspend fun finish() = clip.finish()

    override suspend fun delivered() = clip.delivered()

    override suspend fun discard() = clip.discard()
}

class PhotoShot(private val still: StillShot, private val deleteFile: suspend (String) -> Unit) : ShotSource {
    override val kind = Kind.KIND_PHOTO

    override suspend fun finish() = ClipResult.Done(still.file)

    override suspend fun delivered() = Unit

    override suspend fun discard() = deleteFile(still.file)
}

@JvmInline
value class ShotKey(val value: Long)

sealed interface ShotPhase {
    data object Finishing : ShotPhase

    data object Waiting : ShotPhase

    data class Sending(val progress: Float) : ShotPhase

    data class Failed(val error: ClientError) : ShotPhase

    data class Posted(val media: MediaId) : ShotPhase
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
)

sealed interface StripItem {
    val id: Any
    val at: Instant
    val rooms: Set<RoomId>

    data class Shot(val shot: CaptureShot) : StripItem {
        override val id get() = shot.key
        override val at get() = shot.takenAt
        override val rooms get() = shot.rooms
    }

    data class Post(val ref: MediaRef, override val rooms: Set<RoomId>, override val at: Instant, val shot: ShotKey? = null) : StripItem {
        override val id: Any get() = shot ?: ref.id
    }
}

val StripItem.media: MediaId?
    get() = when (this) {
        is StripItem.Post -> ref.id
        is StripItem.Shot -> (shot.phase as? ShotPhase.Posted)?.media
    }

@Immutable
data class CaptureShotsUi(val items: List<StripItem> = emptyList(), val count: Int = 0, val online: Boolean = true) {
    val full: Boolean get() = count >= MAX_POSTS
    val shots: List<CaptureShot> get() = items.mapNotNull { (it as? StripItem.Shot)?.shot }
    val undoable: CaptureShot? get() = (items.firstOrNull() as? StripItem.Shot)?.shot?.takeIf { it.ofThisVisit }
}

private data class Taken(
    val shots: List<CaptureShot> = emptyList(),
    val takenBack: Set<UploadId> = emptySet(),
    val forgottenPosts: Map<MediaId, ShotKey> = emptyMap(),
    val removed: Set<String> = emptySet(),
)

private class Delivery(val source: ShotSource) {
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
        val shot = CaptureShot(key, source.kind, cover, setOf(room), takenAt, ofThisVisit = visit == this.visit)
        taken.update { it.copy(shots = it.shots + shot) }
        start(key)
        return key
    }

    fun retry(key: ShotKey) {
        val shot = shot(key)?.takeIf { it.phase is ShotPhase.Failed } ?: return
        if (shot.upload == null) return start(key)
        work.launch {
            attempt { agent.retryUpload(shot.upload) }.onFailure { error -> change(key) { copy(refusal = error.asClientError()) } }
        }
    }

    // The upload may be queued, half sent or already a post: which one is known only once the running step has ended.
    fun undo(key: ShotKey) {
        val undone = shot(key) ?: return
        val delivery = deliveries.getValue(key)
        taken.update { now -> now.copy(shots = now.shots.filter { it.key != key }, takenBack = now.takenBack + setOfNotNull(undone.upload)) }
        settle {
            delivery.job?.cancelAndJoin()
            val upload = delivery.upload
            if (upload == null) {
                deliveries -= key
                attempt { delivery.source.discard() }
                return@settle
            }
            taken.update { it.copy(takenBack = it.takenBack + upload) }
            attempt { agent.takeBackUpload(upload) }
                .onSuccess {
                    deliveries -= key
                    attempt { delivery.source.discard() }
                }
                .onFailure { error -> bringBack(undone.copy(upload = upload, refusal = error.asClientError()), upload) }
        }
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
        taken.value.shots.filter { it.isLeftToOthers }.forEach { forget(it.key) }
    }

    fun hide(removed: Set<String>) = taken.update { it.copy(removed = removed) }

    private val CaptureShot.isLeftToOthers get() = !ofThisVisit && (phase is ShotPhase.Posted || phase is ShotPhase.Failed && upload != null)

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
        val life = lifetimeOf(agent.model.value.me?.content?.settings, shot.kind).duration
        return attempt { agent.post(LocalFile(file), shot.kind, shot.rooms, life, notify = true) }
            .onSuccess { upload ->
                delivery.postedTo = shot.rooms
                delivery.upload = upload
                change(key) { copy(phase = ShotPhase.Waiting, upload = upload) }
                attempt { delivery.source.delivered() }
            }
            .onFailure { error -> change(key) { copy(phase = ShotPhase.Failed(error.asClientError())) } }
            .getOrNull()
    }

    // The model lags the return of post(), and an upload may leave it a moment before its post is there.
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
        val media = (shot(key)?.phase as? ShotPhase.Posted)?.media
        taken.update { now ->
            now.copy(
                shots = now.shots.filter { it.key != key },
                forgottenPosts = if (media == null) now.forgottenPosts else now.forgottenPosts + (media to key),
            )
        }
        delivery?.job?.cancel()
        delivery?.let { settle { attempt { it.source.discard() } } }
    }

    private fun bringBack(shot: CaptureShot, upload: UploadId) {
        taken.update { now -> now.copy(shots = (now.shots + shot).sortedBy { it.key.value }, takenBack = now.takenBack - upload) }
        deliveries.getValue(shot.key).job = work.launch { follow(shot.key, upload) }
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

private fun project(taken: Taken, model: AppModel): CaptureShotsUi {
    val me = model.me?.account
    val live = model.media.items
        .flatMap { (room, items) -> items.filter { it.owner == me }.map { room to it } }
        .groupBy { (_, item) -> item.ref.id }
    val shown = taken.shots.mapNotNull { shot -> shot.upload?.let(model.media.postIds::get) }
    val leaving = taken.takenBack.mapNotNull(model.media.postIds::get)
    val posts = (live - shown.toSet() - leaving.toSet()).values.map { entries ->
        val item = entries.first().second
        StripItem.Post(item.ref, entries.mapTo(mutableSetOf()) { it.first }, item.postedAt ?: item.expiresAt, taken.forgottenPosts[item.ref.id])
    }
    val shots = taken.shots.asReversed().filter { shot -> (shot.phase as? ShotPhase.Posted)?.let { it.media in live } ?: true }.map(StripItem::Shot)
    val underWay = model.media.uploads.count { it.status !is UploadStatus.Failed && model.media.postIds[it.id] !in live }
    val notInModelYet = taken.shots.count { shot ->
        val upload = shot.upload
        val counted = upload != null && (model.media.uploads.any { it.id == upload } || model.media.postIds[upload] in live)
        !counted && (shot.phase == ShotPhase.Finishing || shot.phase == ShotPhase.Waiting)
    }
    val removed = live.keys.filterTo(mutableSetOf()) { it.bytes.hex() in taken.removed }
    return CaptureShotsUi(
        items = (shots + posts).filterNot { it.media in removed }.sortedByDescending { it.at },
        count = live.size - removed.size + underWay + notInModelYet,
        online = model.session is SessionState.Online,
    )
}
