package app.fresence.client.media

import app.fresence.client.collect.CLIP_PREFIX
import app.fresence.client.collect.PHOTO_PREFIX
import app.fresence.client.collect.isMedia
import app.fresence.client.crypto.CryptoException
import app.fresence.client.crypto.SEAL_OVERHEAD
import app.fresence.client.crypto.durationOf
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.photoOpener
import app.fresence.client.crypto.sealPhoto
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.RefusedWrites
import app.fresence.client.delivery.copiesOf
import app.fresence.client.delivery.publish.Publisher
import app.fresence.client.delivery.publish.expiry
import app.fresence.client.delivery.publish.liveAt
import app.fresence.client.delivery.publish.nextMediaExpiry
import app.fresence.client.delivery.publish.replacingMedia
import app.fresence.client.delivery.publish.withPostsWithdrawn
import app.fresence.client.delivery.publish.withdrawnKey
import app.fresence.client.delivery.roomsWithout
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.rooms.RoomReason
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rpc.IN_DOUBT_REASONS
import app.fresence.client.rpc.LimitPasses
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.REASON_CONFLICT
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.await
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.rpc.limitKind
import app.fresence.client.rpc.provesNotStored
import app.fresence.client.rpc.toClientError
import app.fresence.client.rpc.traced
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.MAX_PHOTO_SOURCE_BYTES
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.RoomElements
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.derived
import app.fresence.client.runtime.launchOwned
import app.fresence.client.runtime.pause
import app.fresence.client.store.AtomicFile
import app.fresence.client.store.OutboxStore
import app.fresence.client.store.UPLOAD_DIR
import app.fresence.client.store.refusalOf
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.EXCHANGE_MAX_LIFE
import app.fresence.model.LocalFile
import app.fresence.model.MAX_POSTS
import app.fresence.model.MEDIA_MAX_BYTES
import app.fresence.model.MediaId
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.MediaState
import app.fresence.model.REASON_EXCHANGE_UNSUPPORTED
import app.fresence.model.REASON_POST_LIMIT
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.model.isWithdrawn
import app.fresence.model.photoFormat
import app.fresence.model.wire
import fresence.content.v1.Answer
import fresence.content.v1.Clip
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Note
import fresence.errors.v1.ErrorReason
import fresence.local.v1.ClipTrim
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox
import fresence.local.v1.PendingExchange
import fresence.local.v1.PendingUpload
import fresence.local.v1.WantedMedia
import fresence.media.v1.DeleteMediaRequest
import fresence.media.v1.GetMediaRequest
import fresence.media.v1.MediaServiceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.Source
import okio.buffer
import okio.source
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private typealias WireInstant = com.squareup.wire.Instant

const val MEDIA_CHUNK_BYTES = 1 shl 20
private val PACE_TICK = 500.milliseconds

private val MAX_TTL = 7.days
private val MIN_TTL = 1.seconds
private val UPLOAD_FIRST_WAIT = 1.seconds
private val UPLOAD_MAX_WAIT = 1.minutes
private val TRANSIENT_FAILURES = setOf(REASON_CONFLICT, "unavailable") + IN_DOUBT_REASONS
private const val CLIP_EXTENSION = ".mp4"
private const val PENDING_SUFFIX = ".new"
private const val WHOLE_SUFFIX = ".whole.mp4"
private const val CUT_SUFFIX = ".cut.mp4"
private const val TRIMMED_SUFFIX = ".trimmed"
private const val PARALLEL_DOWNLOADS = 2
private const val DOWNLOAD_BUFFER = 64 * 1024
private const val MAX_RESTARTS = 3
private const val HTTP_NOT_FOUND = 404

// Released readers tell a withdrawn copy only by their own clock, which may be behind the writer's.
private val WITHDRAWN_EXPIRY = wireOf(Instant.fromEpochSeconds(1))
private val OPEN_UPLOADS_REASON = ErrorReason.ERROR_REASON_MEDIA_UPLOAD_QUOTA.wire
private val STORAGE_REASON = ErrorReason.ERROR_REASON_MEDIA_QUOTA.wire
private val REASON_MEDIA_NOT_FOUND = ErrorReason.ERROR_REASON_MEDIA_NOT_FOUND.wire
private val REASON_MEDIA_NOT_OWNER = ErrorReason.ERROR_REASON_MEDIA_NOT_OWNER.wire

internal fun ClientError.passesWhenFreed(): Boolean = this is ClientError.Limit && limitKind()?.passes == LimitPasses.WhenFreed

// Takes the first frame of a clip as a ThumbHash, the platform's decoder.
fun interface ClipThumbnails {
    fun thumbhash(file: LocalFile): ByteString?
}

// Writes the given part of a clip into another file, the platform's encoder.
fun interface ClipTrimmer {
    suspend fun trim(clip: File, start: Duration, end: Duration, muted: Boolean, into: File)
}

internal const val REASON_CLIP_TRIM_FAILED = "clip_trim_failed"

const val MAX_PHOTO_SIDE = 2048
const val PHOTO_QUALITY = 88

private class Running(val id: UploadId, val job: Job)

// Photos and clips: an upload queue that survives restarts, the tus transfer, the elements that announce a post to
// its rooms, and the download side. A post is sealed under its own key before anything leaves the device; the key
// travels only inside the element, which reaches the rooms of the post.
class Media internal constructor(
    private val env: CoreEnv,
    private val http: OkHttpClient,
    origin: String,
    private val rpc: MediaServiceClient,
    private val session: Session,
    private val identity: Identity,
    private val synced: StateFlow<Boolean>,
    private val rooms: Rooms,
    private val publisher: Publisher,
    private val outbox: OutboxStore,
    private val serverClock: ServerClock,
    private val random: RandomSource,
    private val elements: StateFlow<RoomElements?>,
    exchangePhotos: Flow<List<MediaRef>?>,
    private val exchangedNow: () -> List<MediaRef>?,
    private val peeled: (RoomId, Answer) -> Boolean,
    private val dir: File,
    private val mediaDir: File,
    private val trimmer: ClipTrimmer?,
    private val thumbnails: ClipThumbnails? = null,
    private val photos: PhotoEncoder? = null,
    private val chunkBytes: Int = MEDIA_CHUNK_BYTES,
    private val backoffRandom: Random = Random.Default,
    private val reconnect: Reconnect = Reconnect(),
) {
    private val tus = Tus(http, origin)
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val running = MutableStateFlow<Running?>(null)
    private val failures = MutableStateFlow<Map<UploadId, ClientError>>(emptyMap())
    private val progress = MutableStateFlow<Map<UploadId, Long>>(emptyMap())

    // Outlives `progress`, which is dropped while an upload waits offline.
    private val reached = MutableStateFlow<Map<UploadId, Long>>(emptyMap())
    private val speed = UploadSpeed()
    private val expiryTicks = MutableStateFlow(0)
    private val refused = RefusedWrites<UploadId>(env.pace, backoffRandom)
    private val sentOp = MutableStateFlow<MediaOp?>(null)
    private val uploads = OutboxLoop(
        name = "media_uploads",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = UPLOAD_FIRST_WAIT,
        cap = UPLOAD_MAX_WAIT,
        random = backoffRandom,
        next = ::nextUpload,
        send = ::upload,
        classify = ::uploadFailed,
    )
    private val mediaOps = OutboxLoop(
        name = "media_operations",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = 1.seconds,
        cap = 1.minutes,
        random = backoffRandom,
        next = ::nextOperation,
        send = ::sendQueued,
        classify = ::operationFailed,
    )
    private val screen = MutableStateFlow<Set<MediaId>>(emptySet())
    private val fetchWake = Channel<Unit>(Channel.CONFLATED)
    private val files = MutableStateFlow<Map<MediaId, String>>(emptyMap())
    private val unavailable = MutableStateFlow<Set<MediaId>>(emptySet())
    private val held = MutableStateFlow<Set<String>>(emptySet())
    private val postIds = MutableStateFlow<Map<UploadId, MediaId>>(emptyMap())

    internal val sendingOp: StateFlow<MediaOp?> = sentOp

    // Null until the first value computed from the stored sections: only then does an absent post mean it is gone.
    private val delivered: StateFlow<Map<RoomId, List<MediaItem>>?> = combine(
        elements,
        publisher.posted,
        identity.state.map { (it as? IdentityState.Ready)?.account }.distinctUntilChanged(),
        expiryTicks,
        serverClock.heard,
    ) { elements, posted, account, _, _ -> elements?.let { itemsOf(it, posted, account) } }.stateIn(env.scope, SharingStarted.Eagerly, null)

    // Every file this device keeps. An exchange that names the id of a post must not replace the key of that post.
    private val wanted: StateFlow<List<MediaRef>?> = combine(delivered, exchangePhotos.distinctUntilChanged()) { items, exchanged ->
        if (items == null || exchanged == null) return@combine null
        val posts = items.values.flatten().sortedByDescending { it.postedAt ?: Instant.DISTANT_PAST }.map { it.ref }.distinctBy { it.id }
        val postIds = posts.mapTo(HashSet()) { it.id }
        exchanged.filter { it.id !in postIds }.distinctBy { it.id } + posts
    }.stateIn(env.scope, SharingStarted.Eagerly, null)

    private val uploadRows = outbox.state.map { it.uploads }.distinctUntilChanged()

    // What uploadsOf reads beside the outbox.
    internal val uploadSteps: List<StateFlow<*>> = listOf(failures, progress)

    val state: StateFlow<MediaState> = env.derived(uploadRows, failures, progress, delivered, files, unavailable, postIds) {
        val items = delivered.value
        val uploading = uploadsOf(outbox.state.value)
        MediaState(uploading, items.orEmpty(), files.value, unavailable.value, itemsRead = items != null, postIds = postIds.value)
    }

    internal fun start() {
        // Read before anything can be queued: what an earlier process held has no editor left to release it.
        val leftHeld = outbox.state.value.uploads.filter { it.held }.map { UploadId(it.id) }
        launch {
            for (id in leftHeld) catchNonCancel({ e -> env.log.warn("held_upload_not_released", "upload_id" to id.value, cause = e) }) { releaseUpload(id) }
        }
        val (tried, untried) = outbox.state.value.uploads.filter { it.trim != null }.partition { checkNotNull(it.trim).tries > 0 }
        failures.update { failed -> failed + tried.associate { UploadId(it.id) to ClientError.Failed(REASON_CLIP_TRIM_FAILED) } }
        val unnamed = unnamedFiles()
        launch {
            withContext(env.dispatchers.io) { unnamed.forEach { it.delete() } }
            for (id in untried.map { UploadId(it.id) }) catchNonCancel({ e -> trimFailed(id, e) }) { change(id) { it.trimmedAgain() } }
            trimLoop()
        }
        launch { uploads.wake() }
        launch { uploads.run() }
        launch { refused.wakeWhenDue(uploads::wake) }
        launch { mediaOps.run() }
        launch { expiryLoop() }
        launch { dropLoop() }
        launch { downloadLoop() }
        launch { sizeLoop() }
        launch { reconnect.count.drop(1).collect { wake() } }
        launch { rooms.state.map { it.notYetJoined() }.distinctUntilChanged().collect { uploads.wake() } }
    }

    // What a killed process left of a trim or a finished upload, unencrypted copies included.
    private fun unnamedFiles(): List<File> {
        val box = outbox.state.value
        val named = (box.uploads + box.exchanges.mapNotNull { it.upload }).mapTo(HashSet()) { File(dir, it.sealed_path) }
        return File(dir, UPLOAD_DIR).listFiles().orEmpty().filter { it !in named }
    }

    fun close() {
        jobs.cancel()
    }

    // Seals the file under a fresh key, queues the upload and returns at once; the transfer runs in the background.
    // A refusal that does not depend on the network (size, lifetime, rooms, the 16 section limit) comes from here.
    suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean, held: Boolean): UploadId {
        if (kind != MediaKind.KIND_PHOTO && kind != MediaKind.KIND_CLIP) throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_KIND_INVALID.wire)
        if (ttl <= Duration.ZERO || ttl > MAX_TTL) throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)
        if (rooms.isEmpty()) throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_ROOMS_INVALID.wire)
        return enqueue(file, kind, rooms, ttl, notify, MAX_PHOTO_SIDE) { box, upload -> box.copy(uploads = box.uploads + upload.copy(held = held)) }
    }

    suspend fun releaseUpload(id: UploadId) {
        outbox.edit { box -> box.withUpload(id.value) { it.copy(held = false) } }
        uploads.wake()
    }

    suspend fun sendTrimmed(id: UploadId, start: Duration, end: Duration, muted: Boolean) {
        val trim = ClipTrim(start = wireDuration(start), end = wireDuration(end), muted = muted)
        change(id) { if (it.held) it.copy(held = false, trim = trim) else it }
    }

    private fun PendingUpload.trimmedAgain() = copy(trim = trim?.let { it.copy(tries = it.tries + 1) })

    // An upload that leaves the queue cancels its trim.
    private suspend fun trimLoop() {
        combine(uploadRows, failures) { rows, failed ->
            rows.firstOrNull { it.trim != null && UploadId(it.id) !in failed }?.let { UploadId(it.id) to checkNotNull(it.trim) }
        }.distinctUntilChanged().collectLatest { next ->
            val (id, trim) = next ?: return@collectLatest
            catchNonCancel({ e -> trimFailed(id, e) }) { pending(id)?.let { trim(it, trim) } }
        }
    }

    private fun trimFailed(id: UploadId, cause: Exception) {
        env.log.warn("clip_trim_failed", "upload_id" to id.value, cause = cause)
        if (pending(id) != null) failures.update { it + (id to ClientError.Failed(REASON_CLIP_TRIM_FAILED)) }
    }

    private suspend fun trim(upload: PendingUpload, trim: ClipTrim) {
        val trimmer = trimmer ?: throw ClientError.Failed(REASON_CLIP_TRIM_FAILED)
        val key = checkNotNull(upload.element?.clip?.key) { "a trim of an upload that is no clip" }
        val whole = File(dir, upload.sealed_path + WHOLE_SUFFIX)
        val cut = File(dir, upload.sealed_path + CUT_SUFFIX)
        try {
            val plain = unseal(MediaRef(MediaId(upload.media_id), upload.kind, key), upload)
            withContext(env.dispatchers.io) { whole.writeBytes(plain) }
            try {
                withContext(env.dispatchers.io) {
                    trimmer.trim(whole, durationOf(checkNotNull(trim.start)), durationOf(checkNotNull(trim.end)), trim.muted, cut)
                }
            } catch (e: LinkageError) {
                throw IOException("no encoder", e)
            } catch (e: OutOfMemoryError) {
                throw IOException("the encoder ran out of memory", e)
            }
            val file = LocalFile(cut.path)
            val source = withContext(env.dispatchers.io) { readFile(file, MEDIA_MAX_BYTES) }
            val (trimmed, template) = withContext(env.dispatchers.default) { prepare(file, upload.kind, source, MAX_PHOTO_SIDE) }
            withContext(NonCancellable) { replaceWhole(upload, trimmed, template) }
        } finally {
            withContext(NonCancellable + env.dispatchers.io) {
                whole.delete()
                cut.delete()
            }
        }
    }

    private suspend fun replaceWhole(upload: PendingUpload, trimmed: ByteArray, template: Element) {
        val sealed = sealPhoto(random, trimmed)
        val name = upload.sealed_path + TRIMMED_SUFFIX
        try {
            withContext(env.dispatchers.io) { AtomicFile(File(dir, name)).write(sealed.blob) }
            change(UploadId(upload.id)) {
                it.copy(sealed_path = name, size = sealed.blob.size.toLong(), element = template.withKey(sealed.key), trim = null)
            }
        } finally {
            val unused = if (pending(UploadId(upload.id))?.sealed_path == name) upload.sealed_path else name
            withContext(env.dispatchers.io) { AtomicFile(File(dir, unused)).delete() }
        }
        uploads.wake()
    }

    internal suspend fun askForPhoto(file: LocalFile, room: RoomId, note: Note): UploadId =
        exchange(file, room, EXCHANGE_MAX_LIFE, PendingExchange(content = Content(note = note)))

    internal suspend fun answerWithPhoto(file: LocalFile, room: RoomId, answer: Answer, opens: MediaId, noteEndsAt: Instant): UploadId {
        val left = noteEndsAt - serverClock.now()
        if (left < MIN_TTL) throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)
        return exchange(file, room, left, PendingExchange(content = Content(answer = answer), answers = opens.bytes, ends_at = wireOf(noteEndsAt)))
    }

    private suspend fun exchange(file: LocalFile, room: RoomId, life: Duration, exchange: PendingExchange): UploadId =
        enqueue(file, MediaKind.KIND_PHOTO, setOf(room), life, notify = false, EXCHANGE_PHOTO_SIDE) { box, upload ->
            if (upload.rooms.isEmpty()) throw ClientError.NotFound(RoomReason.NOT_FOUND)
            box.queueing(exchange.copy(upload = upload))
        }

    private suspend fun enqueue(
        file: LocalFile,
        kind: MediaKind,
        rooms: Set<RoomId>,
        ttl: Duration,
        notify: Boolean,
        maxSide: Int,
        add: (Outbox, PendingUpload) -> Outbox,
    ): UploadId {
        val departedBefore = outbox.departures
        val known = this.rooms.state.value.rooms.keys
        if (!known.containsAll(rooms)) throw ClientError.NotFound(RoomReason.NOT_FOUND)
        val sourceLimit = if (kind == MediaKind.KIND_PHOTO && photos != null) MAX_PHOTO_SOURCE_BYTES else MEDIA_MAX_BYTES
        val source = withContext(env.dispatchers.io) { readFile(file, sourceLimit) }
        val (plain, template) = withContext(env.dispatchers.default) { prepare(file, kind, source, maxSide) }
        val id = UploadId(random.bytes(UPLOAD_ID_BYTES).toByteString().hex())
        val sealed = sealPhoto(random, plain)
        val name = "$UPLOAD_DIR/${id.value}"
        val now = serverClock.now()
        val body = template.withKey(sealed.key)
        val upload = PendingUpload(
            id = id.value,
            kind = kind,
            sealed_path = name,
            rooms = rooms.map { it.bytes },
            created_at = wireOf(now),
            ttl = wireDuration(ttl),
            notify_at = if (notify) wireOf(now) else null,
            element = body,
            size = sealed.blob.size.toLong(),
        )
        try {
            try {
                withContext(env.dispatchers.io) { AtomicFile(File(dir, name)).write(sealed.blob) }
            } catch (e: IOException) {
                env.log.warn("media_file_write_failed", cause = e)
                throw ClientError.Failed("media_unreadable")
            }
            outbox.edit { box ->
                val open = this.rooms.state.value.rooms.filterValues { !it.leaving && !it.refused }.keys
                val kept = upload.rooms.filter { RoomId(it) in open && outbox.departures[it] == departedBefore[it] }
                add(box, upload.copy(rooms = kept))
            }
        } finally {
            if (pending(id) == null) finish(upload)
        }
        uploads.wake()
        return id
    }

    suspend fun retry(id: UploadId) {
        if (wouldPassPostLimit(id)) throw ClientError.Limit(REASON_POST_LIMIT, null)
        refused.accepted(id)
        outbox.edit { box ->
            box.withExchange(id.value) { if (it.gone) it else it.copy(refused = null) }.withUpload(id.value) { it.trimmedAgain() }
        }
        failures.update { it - id }
        uploads.wake()
    }

    // A failed upload holds no place among the posts, so sending it again takes one.
    private fun wouldPassPostLimit(id: UploadId): Boolean {
        val box = outbox.state.value
        val failed = uploadsOf(box).filter { it.status is UploadStatus.Failed }.mapTo(HashSet()) { it.id }
        if (id !in failed) return false
        val live = elements.value?.let(::livePosts).orEmpty()
        val underWay = box.uploads.map { UploadId(it.id) }.count { it !in failed && postIds.value[it] !in live }
        return live.size + underWay >= MAX_POSTS
    }

    private fun livePosts(elements: RoomElements): Set<MediaId> {
        val account = (identity.state.value as? IdentityState.Ready)?.account
        return itemsNow(elements).values.flatten().filter { it.owner == account }.mapTo(HashSet()) { it.ref.id }
    }

    // Every way a post goes out passes here: a new one, a tapped retry, a resend after a restart or a freed quota.
    private suspend fun requirePlaceAmongPosts(id: UploadId) {
        val post = outbox.state.value.uploads.firstOrNull { it.id == id.value } ?: return
        val others = livePosts(elements.filterNotNull().first()) - MediaId(post.media_id)
        if (others.size >= MAX_POSTS) throw ClientError.Limit(REASON_POST_LIMIT, null)
    }

    suspend fun cancel(id: UploadId, orDelete: Boolean) {
        var upload = pending(id) ?: return if (orDelete) deletePublished(id) else Unit
        outbox.edit { box ->
            upload = box.upload(id.value) ?: upload
            val ids = elementIds(MediaId(upload.media_id))
            val posted = box.media.firstOrNull { it.key in ids }
            val element = posted?.element
            val next = box.withoutUpload(id.value)
            if (element == null) {
                if (upload.media_id.size == 0) {
                    next
                } else {
                    next.copy(media_ops = next.media_ops + MediaOp(media_id = upload.media_id, delete = true, queued_at = wireOf(serverClock.now())))
                }
            } else {
                val now = serverClock.now()
                next.replacingMedia(ids, posted.copy(key = withdrawnKey(element.id), element = deletedCopy(element, now)))
                    .copy(media_ops = next.media_ops + MediaOp(media_id = upload.media_id, delete = true, queued_at = wireOf(now)))
            }
        }
        abandon(upload)
    }

    // The note this answer was for is over: the row stays to say so, and nothing of the shot goes out.
    internal suspend fun dropAnswer(id: UploadId) {
        var dropped: PendingUpload? = null
        outbox.edit { box ->
            val waiting = box.exchange(id.value)?.takeIf { !it.gone } ?: return@edit box
            val upload = waiting.upload ?: return@edit box
            dropped = upload
            val next = box.withExchange(id.value) { it.dropped() }
            if (upload.media_id.size == 0) return@edit next
            next.copy(media_ops = next.media_ops + MediaOp(media_id = upload.media_id, delete = true, queued_at = wireOf(serverClock.now())))
        }
        abandon(dropped ?: return)
    }

    private suspend fun abandon(upload: PendingUpload) {
        val id = UploadId(upload.id)
        running.value?.takeIf { it.id == id }?.job?.cancelAndJoin()
        finish(upload)
        uploads.retryNow()
        mediaOps.retryNow()
        if (upload.location.isNotEmpty()) {
            catchNonCancel({ e -> env.log.info("media_terminate_failed", "upload_id" to id.value, cause = e) }) {
                session.call { tus.terminate(upload.location) }
            }
        }
        release(OPEN_UPLOADS_REASON)
    }

    private suspend fun deletePublished(id: UploadId) {
        val media = postIds.value[id] ?: return
        if (ownPost(media) != null) delete(media)
    }

    suspend fun notifyUpload(id: UploadId) {
        val now = wireOf(serverClock.now())
        var queued = false
        outbox.edit { box ->
            queued = box.uploads.any { it.id == id.value }
            box.copy(uploads = box.uploads.map { if (it.id == id.value) it.copy(notify_at = now) else it })
        }
        if (!queued) postIds.value[id]?.let { notify(it) }
    }

    // A photo of an exchange is no post, so it leaves the server by its id alone; one still named by its upload is not there.
    internal suspend fun release(media: ByteString) {
        if (media.size == 0 || media.size == UPLOAD_ID_BYTES) return
        outbox.edit { box ->
            if (box.media_ops.any { it.delete && it.media_id == media }) return@edit box
            box.copy(media_ops = box.media_ops + MediaOp(media_id = media, delete = true, queued_at = wireOf(serverClock.now())))
        }
        mediaOps.retryNow()
    }

    suspend fun delete(media: MediaId) {
        val (element, audience) = requireOwnPost(media)
        val now = serverClock.now()
        val expired = deletedCopy(element, now)
        val op = MediaOp(media_id = media.bytes, delete = true, queued_at = wireOf(now))
        val logged = roomsLogging(element)
        outbox.edit { box ->
            val withdrawn = withdrawnKey(element.id)
            val left = audience.map { it.bytes }.toSet() - box.roomsWithout(element.id, logged)
            val gone = left + box.media.firstOrNull { it.key == withdrawn }?.rooms.orEmpty()
            box.replacingMedia(setOf(element.id, withdrawn), WantedMedia(withdrawn, expired, gone.toList()))
                .copy(media_ops = box.media_ops + op)
        }
        mediaOps.retryNow()
    }

    // A post another own device published keeps going to its old rooms from there: the rooms taken off get an
    // expired copy, by which that device takes them off too.
    suspend fun setRooms(media: MediaId, rooms: Set<RoomId>) {
        if (rooms.isEmpty()) return delete(media)
        if (!this.rooms.state.value.rooms.keys.containsAll(rooms)) throw ClientError.NotFound(RoomReason.NOT_FOUND)
        val (element, audience) = ownPost(media) ?: throw ClientError.NotFound(REASON_MEDIA_NOT_FOUND)
        if (rooms == audience) return
        val now = serverClock.now()
        val elsewhere = publisher.sectionsElsewhere().copiesOf(element.id).isNotEmpty()
        val expired = restamp(element.withExpiry(WITHDRAWN_EXPIRY), over = element, now)
        publisher.moveMedia(element, rooms, update = { wanted ->
            val current = checkNotNull(wanted.element)
            val moved = restamp(current, over = current, now)
            wanted.copy(element = moved, rooms = rooms.map { it.bytes }, rooms_at = moved.observed_at)
        }, expired = expired, left = if (elsewhere) audience - rooms else emptySet(), logged = roomsLogging(element))
    }

    private fun roomsLogging(element: Element): Set<ByteString> {
        val here = publisher.ownSections().filterValues { section -> section.elements.any { it.id == element.id } }.keys
        return (here + otherDevicePost(setOf(element.id))?.second.orEmpty()).mapTo(mutableSetOf()) { it.bytes }
    }

    private fun remainingOf(element: Element, now: Instant): Duration = maxOf(element.expiry?.minus(now) ?: Duration.ZERO, 1.seconds)

    private fun deletedCopy(element: Element, now: Instant): Element = restamp(element.withExpiry(WITHDRAWN_EXPIRY), over = element, now)
        .copy(deleted = true)

    // Readers keep the copy with the newest observed_at, so a restamp must outrank the copies it replaces, a withdrawal of
    // another own device included, even when this device's clock is behind the one that stamped them.
    private fun restamp(copy: Element, over: Element, now: Instant): Element {
        val replaced = publisher.sectionsElsewhere().copiesOf(over.id) + over
        val after = replaced.mapNotNull { it.observed_at }.maxOfOrNull { instantOf(it) + 1.milliseconds }?.let { maxOf(now, it) } ?: now
        return copy.copy(observed_at = wireOf(after), valid_for = wireDuration(remainingOf(over, now)))
    }

    // Republishes the post with notify_at now; the viewers of its rooms treat a newer notify_at as a ping.
    suspend fun notify(media: MediaId) {
        val (element, audience) = ownPost(media) ?: throw ClientError.NotFound(REASON_MEDIA_NOT_FOUND)
        val now = serverClock.now()
        val ping = { current: Element ->
            restamp(current.withNotify(wireOf(now)), over = current, now)
        }
        publisher.submitMedia(element, audience, null, update = { wanted ->
            val current = checkNotNull(wanted.element)
            wanted.copy(element = ping(current), rooms_at = wanted.rooms_at ?: current.observed_at)
        })
    }

    // The plaintext of an object. Bytes are checked before the first one is returned: an object that fails its tag
    // is Failed("media_corrupt"), nothing partial.
    suspend fun open(item: MediaRef): Source {
        val ids = elementIds(item.id)
        val own = publisher.postedNow()
        if (own.keys.none { it in ids } && own.values.any { (element, _) -> element.id in ids }) throw ClientError.NotFound(REASON_MEDIA_NOT_FOUND)

        if (isLive(item.id)) {
            try {
                return File(mediaDir, nameOf(item)).source().buffer()
            } catch (_: FileNotFoundException) {
                files.update { it - item.id }
            }
        }
        return Buffer().write(download(item))
    }

    // The posts the screen shows now: they are fetched first.
    fun onScreen(ids: Set<MediaId>) {
        screen.value = ids
    }

    internal fun wake() {
        uploads.wake()
        mediaOps.wake()
        fetchWake.trySend(Unit)
    }

    private fun launch(block: suspend () -> Unit) = env.launchOwned(jobs, block)

    private fun requireOwnPost(media: MediaId): Pair<Element, Set<RoomId>> {
        ownPost(media)?.let { return it }
        val account = (identity.state.value as? IdentityState.Ready)?.account
        if (state.value.items.values.flatten().any { it.ref.id == media && it.owner != account }) throw ClientError.NotAllowed(REASON_MEDIA_NOT_OWNER)
        throw ClientError.NotFound(REASON_MEDIA_NOT_FOUND)
    }

    private fun ownPost(media: MediaId): Pair<Element, Set<RoomId>>? {
        val ids = elementIds(media)
        val own = publisher.postedNow()
        own.entries.firstOrNull { it.key in ids }?.let { return it.value }
        if (own.values.any { (element, _) -> element.id in ids }) return null
        return otherDevicePost(ids)
    }

    private fun elementIds(media: MediaId): Set<String> = media.bytes.hex().let { setOf("$PHOTO_PREFIX$it", "$CLIP_PREFIX$it") }

    private fun otherDevicePost(ids: Set<String>): Pair<Element, Set<RoomId>>? {
        val account = (identity.state.value as? IdentityState.Ready)?.account ?: return null
        val shown = elements.value.orEmpty().mapNotNull { (room, byAccount) ->
            val copies = byAccount[account].orEmpty().values.flatMap { it.values }.filter { it.id in ids && it.observed_at != null }
            copies.maxByOrNull(::observedAt)?.takeUnless { it.isWithdrawn() }?.let { room to it }
        }.toMap()
        val newest = shown.values.maxByOrNull(::observedAt) ?: return null
        return newest to shown.keys
    }

    private fun observedAt(element: Element): Instant = instantOf(checkNotNull(element.observed_at))

    private fun readFile(file: LocalFile, limit: Int): ByteArray {
        val source = File(file.path)
        val length = try {
            source.length()
        } catch (e: SecurityException) {
            throw ClientError.Failed("media_unreadable").also { env.log.warn("media_file_read_failed", cause = e) }
        }
        if (length + SEAL_OVERHEAD > limit) throw ClientError.Limit(ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE.wire, null)
        return readingFile { source.readBytes() }
    }

    private inline fun <T> readingFile(read: () -> T): T = try {
        read()
    } catch (e: IOException) {
        env.log.warn("media_file_read_failed", cause = e)
        throw ClientError.Failed("media_unreadable")
    }

    private fun prepare(file: LocalFile, kind: MediaKind, source: ByteArray, maxSide: Int): Pair<ByteArray, Element> {
        if (kind == MediaKind.KIND_CLIP) {
            val thumbhash = thumbnails?.let { it.thumbhash(file) ?: throw ClientError.Failed("clip_unreadable") } ?: ByteString.EMPTY
            return source to Element(clip = Clip(thumbhash = thumbhash))
        }
        val plain = photos?.let {
            it.encode(source, maxSide, PHOTO_QUALITY, null, PhotoEncoding.AVIF) ?: throw ClientError.Failed("photo_unreadable")
        } ?: source
        if (plain.size + SEAL_OVERHEAD > MEDIA_MAX_BYTES) throw ClientError.Limit(ErrorReason.ERROR_REASON_MEDIA_TOO_LARGE.wire, null)
        val format = photoFormat(plain) ?: throw ClientError.Failed("photo_unreadable")
        val photo = fresence.content.v1.Photo(mime = format.mime, width = format.width, height = format.height, thumbhash = photoThumbhash(plain))
        return plain to Element(photo = photo)
    }

    private fun photoThumbhash(photo: ByteArray): ByteString {
        val encoder = photos ?: return ByteString.EMPTY
        val hash = try {
            encoder.thumbhash(photo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            env.log.warn("photo_thumbhash_failed", cause = e)
            return ByteString.EMPTY
        }
        if (hash == null) env.log.warn("photo_thumbhash_failed")
        return hash ?: ByteString.EMPTY
    }

    private suspend fun upload(id: UploadId) {
        var failed: ClientError? = null
        val job = env.scope.launch(jobs + env.dispatchers.default, start = CoroutineStart.LAZY) {
            failed = traced {
                catchNonCancel({ e -> e.toClientError(env.log) }) {
                    requirePlaceAmongPosts(id)
                    transfer(id)
                    null
                }
            }
        }
        running.value = Running(id, job)
        job.start()
        job.join()
        running.value = null
        failed?.let { throw it }
    }

    private suspend fun uploadFailed(id: UploadId, e: Exception): SendOutcome {
        val failed = e.toClientError(env.log)
        if (failed is ClientError.Limit && failed.limitKind()?.passes == LimitPasses.AfterWait) {
            env.log.info("media_upload_limited", "upload_id" to id.value, "reason" to failed.reason, "retry_in" to failed.retryAfter)
            failures.update { it - id }
            return SendOutcome.Retry(failed.retryAfter?.coerceIn(UPLOAD_FIRST_WAIT, UPLOAD_MAX_WAIT), reconnectCuts = false)
        }
        if (failed is ClientError.Offline || failed is ClientError.Gone) {
            failures.update { it - id }
            progress.update { it - id }
            env.log.info("media_upload_offline", "upload_id" to id.value, cause = failed)
            return SendOutcome.Retry()
        }
        val exchange = outbox.state.value.exchange(id.value)
        if (exchange != null && (exchange.gone || exchange.refusedAsOver(failed))) {
            dropAnswer(id)
            return SendOutcome.Done
        }
        failures.update { it + (id to failed) }
        env.log.warn("media_upload_failed", "upload_id" to id.value, cause = failed)
        if (failed.passesWhenFreed()) {
            refused.refuse(id, id, failed)
        } else {
            outbox.edit { box -> box.withExchange(id.value) { it.copy(refused = refusalOf(failed)) } }
        }
        return SendOutcome.Done
    }

    private suspend fun nextUpload(): List<UploadId> {
        synced.first { it }
        val box = outbox.state.value
        val standing = box.standingExchanges().filterNot { box.answersPeeled(it) }
        val joining = rooms.state.value.notYetJoined()
        val head = (standing + box.uploads).firstOrNull { upload ->
            !upload.held && upload.trim == null && upload.rooms.isNotEmpty() && upload.rooms.none { RoomId(it) in joining } && sendable(UploadId(upload.id))
        }
        return listOfNotNull(head?.let { UploadId(it.id) })
    }

    // The server takes an upload only from a member of every room it names.
    private fun RoomsState.notYetJoined(): Set<RoomId> = rooms.filterValues { it.joining && !it.refused }.keys

    // ExchangeEnds drops such an answer, and this loop may reach it first.
    private fun Outbox.answersPeeled(upload: PendingUpload): Boolean {
        val answer = exchange(upload.id)?.content?.answer ?: return false
        return upload.rooms.singleOrNull()?.let { peeled(RoomId(it), answer) } == true
    }

    private fun sendable(id: UploadId): Boolean {
        val failed = failures.value[id] ?: return true
        return failed.passesWhenFreed() && !refused.holds(id, id)
    }

    private fun release(reason: String) {
        failures.update { held -> held.filterValues { it !is ClientError.Limit || it.reason != reason } }
        uploads.wake()
    }

    private class OpSend(val op: MediaOp) {
        var markedNow = false
    }

    private suspend fun nextOperation(): List<OpSend> {
        val op = outbox.state.value.media_ops.firstOrNull() ?: return emptyList()
        synced.first { it }
        return listOf(OpSend(op))
    }

    private suspend fun sendQueued(item: OpSend) {
        item.markedNow = sentOp.value != item.op
        if (!claim(item.op)) return
        traced { sendOperation(item.op) }
        sentOp.value = null
        release(STORAGE_REASON)
    }

    private suspend fun operationFailed(item: OpSend, e: Exception): SendOutcome {
        val outcome = e.toClientError(env.log)
        if (outcome.refused() || (item.markedNow && outcome.provesNotStored())) sentOp.value = null
        return settle(item.op, if (outcome == ClientError.NotSent) ClientError.Offline else outcome, e)
    }

    private suspend fun settle(op: MediaOp, failed: ClientError, cause: Exception): SendOutcome {
        if (failed.refused()) {
            env.log.error("media_operation_refused", "media_id" to op.media_id.hex(), cause = failed)
            outbox.edit { box -> box.copy(media_ops = box.media_ops.filterNot { it == op }) }
            return SendOutcome.Done
        }
        if (failed is ClientError.Offline) {
            env.log.info("media_operation_offline", "media_id" to op.media_id.hex())
            return SendOutcome.Retry()
        }
        if (cause.isIoOutcome()) {
            env.log.warn("media_operation_failed", "media_id" to op.media_id.hex(), cause = cause)
        } else {
            env.log.error("media_operation_failed", "media_id" to op.media_id.hex(), cause = cause)
        }
        return SendOutcome.Retry((failed as? ClientError.Limit)?.retryAfter, reconnectCuts = false)
    }

    // Marked before the request goes; a failure after which it may be on the server leaves it marked until an answer
    // comes, and only the attempt that set the mark may clear it on a failure.
    private suspend fun claim(op: MediaOp): Boolean {
        var queued = false
        outbox.edit { box ->
            queued = box.media_ops.firstOrNull() == op
            if (queued) sentOp.value = op
            box
        }
        return queued
    }

    private fun ClientError.refused() = this is ClientError.NotAllowed || (this is ClientError.Failed && reason !in TRANSIENT_FAILURES)

    private suspend fun sendOperation(op: MediaOp) {
        val ids = elementIds(MediaId(op.media_id))
        try {
            session.write { rpc.DeleteMedia().execute(DeleteMediaRequest(media_id = op.media_id)) }
        } catch (e: ClientError.NotFound) {
            env.log.info("media_delete_missing", "media_id" to op.media_id.hex())
        }
        outbox.edit { box ->
            check(box.media_ops.firstOrNull() == op)
            box.withPostsWithdrawn(ids) { deletedCopy(it, serverClock.now()) }.copy(media_ops = box.media_ops.drop(1))
        }
    }

    private suspend fun transfer(id: UploadId) {
        var restarts = 0
        while (true) {
            var upload = pending(id) ?: return
            if (upload.rooms.isEmpty()) throw ClientError.NotFound(RoomReason.NOT_FOUND)
            if (upload.location.isEmpty()) upload = create(upload)
            val received = session.call { tus.received(upload.location, upload.media_id) }
            if (received == null) {
                if (++restarts > MAX_RESTARTS) throw ClientError.Failed("upload_lost")
                env.log.info("media_upload_restarted", "upload_id" to id.value, "attempt" to restarts)
                change(id) { it.copy(location = "", media_id = ByteString.EMPTY, finishing_at = null, upload_token = ByteString.EMPTY) }
                progress.update { it - id }
                continue
            }
            try {
                send(upload, received)
            } catch (e: ClientError.Failed) {
                if (e.reason == REASON_OFFSET_MISMATCH) continue
                throw e
            }
            publish(pending(id) ?: return)
            return
        }
    }

    private suspend fun create(upload: PendingUpload): PendingUpload {
        check(upload.trim == null) { "the whole clip would be sent" }
        val audience = upload.rooms.map { RoomId(it) }
        val exchange = outbox.state.value.exchange(upload.id)
        val ttl = (exchange?.lifeFrom(serverClock.now()) ?: upload.ttl?.let(::durationOf))?.takeIf { it >= MIN_TTL }
            ?: throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)
        val keys = exchange?.serverKeys().orEmpty()
        val token = upload.upload_token.takeIf { it.size > 0 } ?: random.bytes(UPLOAD_TOKEN_BYTES).toByteString()
        if (upload.upload_token.size > 0) {
            env.log.info("media_upload_token_discarded", "upload_id" to upload.id)
            session.call { tus.discard(token) }
        } else {
            change(UploadId(upload.id)) { it.copy(upload_token = token) }
        }
        val created = session.call { tus.create(upload.size, upload.kind, audience, ttl, token, keys) }
        // Checked before the location is stored: an upload with a stored location goes on after a restart without a create.
        if (!created.actedOnKeys.containsAll(keys.keys)) discardOpen(upload, created)
        env.log.info("media_upload_created", "upload_id" to upload.id, "media_id" to created.mediaId.hex(), "bytes" to upload.size)
        return change(UploadId(upload.id)) { it.copy(location = created.location, media_id = created.mediaId) } ?: upload
    }

    private suspend fun discardOpen(upload: PendingUpload, created: TusUpload): Nothing {
        session.call { tus.terminate(created.location) }
        change(UploadId(upload.id)) { it.copy(upload_token = ByteString.EMPTY) }
        throw ClientError.Failed(REASON_EXCHANGE_UNSUPPORTED)
    }

    private suspend fun send(upload: PendingUpload, from: Received) {
        val id = UploadId(upload.id)
        var received = from
        val start = received.of(upload)
        if (start > 0) env.log.info("media_upload_resumed", "upload_id" to id.value, "offset" to start, "bytes" to upload.size)
        show(id, reached.value[id] ?: start)
        readingFile { withContext(env.dispatchers.io) { RandomAccessFile(File(dir, upload.sealed_path), "r") } }.use { source ->
            while (received is Received.Part) {
                val offset = received.bytes
                if (offset >= upload.size) {
                    env.log.warn("media_upload_not_stored", "upload_id" to id.value, "media_id" to upload.media_id.hex())
                    throw ClientError.Offline
                }
                val length = minOf(chunkBytes.toLong(), upload.size - offset).toInt()
                val chunk = readingFile { withContext(env.dispatchers.io) { readChunk(source, offset, length) } }
                if (offset + chunk.size == upload.size) stampFinishing(id)
                received = session.call {
                    paced(upload, offset + chunk.size, chunk.size) { tus.append(upload.location, upload.media_id, offset, chunk) }
                }
                failures.update { it - id }
            }
        }
        show(id, upload.size)
    }

    fun networkChanged() {
        speed.forget()
    }

    private suspend fun <T> paced(upload: PendingUpload, chunkEnd: Long, chunkBytes: Int, request: suspend () -> T): T = coroutineScope {
        val id = UploadId(upload.id)
        val line = UploadLine(upload.size, reached.value.getValue(id), chunkEnd, chunkBytes, speed.of())
        val sent = env.pace.now()
        val ticker = launch {
            var next = sent
            while (true) {
                next += PACE_TICK
                env.pace.pause(next - env.pace.now())
                show(id, line.at(env.pace.now() - sent))
            }
        }
        request().also {
            val answered = env.pace.now() - sent
            speed.answered(chunkBytes, answered)
            ticker.cancelAndJoin()
            show(id, line.at(answered))
        }
    }

    private fun show(id: UploadId, sent: Long) {
        val shown = reached.updateAndGet { it + (id to maxOf(it[id] ?: 0, sent)) }.getValue(id)
        progress.update { it + (id to shown) }
    }

    private fun Received.of(upload: PendingUpload): Long = when (this) {
        is Received.Part -> bytes
        Received.Stored -> upload.size
    }

    private fun readChunk(source: RandomAccessFile, offset: Long, length: Int): ByteArray {
        source.seek(offset)
        return ByteArray(length).also(source::readFully)
    }

    private suspend fun stampFinishing(id: UploadId) {
        val at = wireOf(serverClock.now())
        change(id) { it.copy(finishing_at = at) }
    }

    private suspend fun publish(upload: PendingUpload) {
        val finished = upload.finishing_at?.let(::instantOf) ?: serverClock.now()
        if (outbox.state.value.exchange(upload.id) != null) return publishExchange(upload, finished)
        val ttl = upload.ttl?.let(::durationOf) ?: throw ClientError.Failed(ErrorReason.ERROR_REASON_MEDIA_TTL_INVALID.wire)
        val audience = upload.rooms.map { RoomId(it) }.toSet()
        val element = announced(upload, finished, ttl)
        postIds.update { it + (UploadId(upload.id) to MediaId(upload.media_id)) }
        keepingSent(upload) {
            publisher.submitMedia(element, audience, upload.id) { it.notifyingIfAsked(pending(UploadId(upload.id))) }
        }
        if (pending(UploadId(upload.id)) == null) {
            finish(upload)
            env.log.info("media_upload_done", "upload_id" to upload.id, "media_id" to upload.media_id.hex())
        }
        release(OPEN_UPLOADS_REASON)
    }

    private suspend fun publishExchange(upload: PendingUpload, finished: Instant) {
        keepingSent(upload) {
            outbox.edit { it.exchangeStored(upload.id, finished) }
            publisher.sendQueuedObjects()
        }
        if (pending(UploadId(upload.id)) != null) throw ClientError.NotFound(RoomReason.NOT_FOUND)
        finish(upload)
        env.log.info("media_exchange_stored", "upload_id" to upload.id, "media_id" to upload.media_id.hex())
        release(OPEN_UPLOADS_REASON)
    }

    // `asked` is read inside the write that takes the upload out, so notifyUpload lands before it or finds it gone.
    private fun WantedMedia.notifyingIfAsked(asked: PendingUpload?): WantedMedia =
        if (asked?.notify_at == null) this else copy(element = element?.let { it.withNotify(it.observed_at) })

    private fun announced(upload: PendingUpload, finished: Instant, ttl: Duration): Element {
        val body = checkNotNull(upload.element) { "pending upload without element" }
        val expires = wireOf(finished + ttl)
        val at = wireOf(finished)
        val notify = upload.notify_at?.let { at }
        val hex = upload.media_id.hex()
        return body.withPost(upload.media_id, expires, at, notify).copy(id = "${prefixOf(body)}$hex", observed_at = at, valid_for = wireDuration(ttl))
    }

    private fun finish(upload: PendingUpload) {
        val id = UploadId(upload.id)
        progress.update { it - id }
        reached.update { it - id }
        failures.update { it - id }
        refused.accepted(id)
        AtomicFile(File(dir, upload.sealed_path)).delete()
    }

    private fun pending(id: UploadId): PendingUpload? = outbox.state.value.upload(id.value)

    private suspend fun change(id: UploadId, edit: (PendingUpload) -> PendingUpload): PendingUpload? {
        outbox.edit { it.withUpload(id.value, edit) }
        return pending(id)
    }

    private suspend fun download(item: MediaRef): ByteArray {
        val url = session.call { rpc.GetMedia().execute(GetMediaRequest(media_id = item.id.bytes)) }.url
        val response = try {
            http.newCall(Request.Builder().url(url).build()).await()
        } catch (e: IOException) {
            throw ClientError.Offline.also { env.log.info("media_download_failed", "media_id" to item.id.bytes.hex(), cause = e) }
        }
        return response.use { r ->
            if (r.code == HTTP_NOT_FOUND) throw ClientError.NotFound(REASON_MEDIA_NOT_FOUND)
            if (!r.isSuccessful) throw app.fresence.client.rpc.fromHttp(r.code)
            withContext(env.dispatchers.io) { decrypt(item, r.body.source()) }
        }
    }

    private fun decrypt(item: MediaRef, source: okio.BufferedSource): ByteArray {
        val opener = photoOpener(item.key)
        val buffer = ByteArray(DOWNLOAD_BUFFER)
        try {
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                opener.update(buffer, 0, read)
            }
            return opener.finish()
        } catch (e: IOException) {
            throw ClientError.Offline
        } catch (e: CryptoException) {
            env.log.warn("media_corrupt", "media_id" to item.id.bytes.hex(), "reason" to e.error.name.lowercase())
            throw ClientError.Failed("media_corrupt")
        }
    }

    // Not `wanted`: it is computed after `delivered`, and a caller opens a post as soon as `delivered` shows it.
    private fun isLive(id: MediaId) =
        delivered.value.orEmpty().values.any { posts -> posts.any { it.ref.id == id } } || exchangedNow().orEmpty().any { it.id == id }

    private fun nameOf(ref: MediaRef) = ref.id.bytes.hex() + if (ref.kind == MediaKind.KIND_CLIP) CLIP_EXTENSION else ""

    private suspend fun downloadLoop() {
        val backoff = Backoff(1.seconds, 1.minutes, backoffRandom)
        wanted.filterNotNull().distinctUntilChangedBy { refs -> refs.map { it.id } }.collectLatest { refs ->
            reconcile(refs)
            val (waiting, stored) = refs.partition { it.waitsForUpload }
            waiting.forEach { unsealWaiting(it) }
            var since = reconnect.count.value
            while (fetchMissing(stored)) {
                env.pace.race(backoff.next()) { fetchWake.receive() }
                reconnect.resetIfSignalled(backoff, since)
                since = reconnect.count.value
            }
            backoff.reset()
        }
    }

    private suspend fun unsealWaiting(ref: MediaRef) {
        val upload = pending(UploadId(ref.id.bytes.hex())) ?: return
        if (ref.id in files.value) return
        catchNonCancel({ e -> env.log.info("media_keep_failed", "upload_id" to upload.id, cause = e) }) {
            keep(ref, unseal(ref, upload), force = false)
        }
    }

    // Deletes the files of photos and clips that are not live and publishes the paths of those that are. It runs only on a value
    // computed from the stored sections, so a start with no network never clears the files.
    private suspend fun reconcile(refs: List<MediaRef>) {
        val names = refs.associate { nameOf(it) to it.id }
        val keep = names.keys + held.value
        val found = withContext(env.dispatchers.io) {
            mediaDir.listFiles().orEmpty().filter { it.name.removeSuffix(PENDING_SUFFIX) !in keep }.forEach { it.delete() }
            names.filter { (name, _) -> File(mediaDir, name).isFile }
        }
        files.update { current -> current.filterKeys { it in names.values } + found.entries.associate { (name, id) -> id to File(mediaDir, name).path } }
        unavailable.update { missing -> missing.filterTo(HashSet()) { it in names.values } }
    }

    // Two at a time, those on screen first, then in the order given. True when a failure is worth another pass.
    private suspend fun fetchMissing(refs: List<MediaRef>): Boolean {
        val retry = MutableStateFlow(false)
        coroutineScope {
            val queue = produce {
                val taken = HashSet<MediaId>()
                while (!retry.value) {
                    val onScreen = screen.value
                    val next = refs.filter { it.id !in taken && it.id !in files.value && it.id !in unavailable.value }
                        .minByOrNull { if (it.id in onScreen) 0 else 1 } ?: break
                    taken += next.id
                    send(next)
                }
            }
            repeat(PARALLEL_DOWNLOADS) {
                launch {
                    for (ref in queue) {
                        val failure = fetch(ref)
                        if (failure != null && !markUnavailable(ref, failure.first, failure.second)) retry.value = true
                    }
                }
            }
        }
        return retry.value
    }

    private suspend fun fetch(ref: MediaRef): Pair<Exception, ClientError>? = traced {
        catchNonCancel({ e -> e to e.toClientError(env.log) }) {
            keep(ref, download(ref), force = false)
            null
        }
    }

    // A post the server does not have, or whose bytes fail their tag, will not come by waiting.
    private fun markUnavailable(ref: MediaRef, cause: Exception, failed: ClientError): Boolean {
        val permanent = failed is ClientError.NotFound || (failed is ClientError.Failed && failed.reason == "media_corrupt")
        if (permanent) {
            env.log.info("media_unavailable", "media_id" to ref.id.bytes.hex(), cause = failed)
            unavailable.update { it + ref.id }
        } else if (failed !is ClientError.Offline) {
            if (cause.isIoOutcome()) {
                env.log.warn("media_fetch_failed", "media_id" to ref.id.bytes.hex(), cause = cause)
            } else {
                env.log.error("media_fetch_failed", "media_id" to ref.id.bytes.hex(), cause = cause)
            }
        }
        return permanent
    }

    private suspend fun keep(ref: MediaRef, plain: ByteArray, force: Boolean) {
        if (!force && !isLive(ref.id)) return
        val file = File(mediaDir, nameOf(ref))
        withContext(env.dispatchers.io) { AtomicFile(file).write(plain) }
        if (force || isLive(ref.id)) files.update { it + (ref.id to file.path) } else withContext(env.dispatchers.io) { file.delete() }
    }

    private suspend fun unseal(ref: MediaRef, upload: PendingUpload): ByteArray =
        withContext(env.dispatchers.io) { File(dir, upload.sealed_path).source().buffer().use { decrypt(ref, it) } }

    // The own file is kept from the sealed upload before its post or exchange goes out, so it never has to come back from the server.
    private suspend fun <T> keepingSent(upload: PendingUpload, submit: suspend () -> T): T {
        val element = upload.element
        val key = element?.photo?.key ?: element?.clip?.key
        if (key == null) return submit()
        val ref = MediaRef(MediaId(upload.media_id), upload.kind, key)
        val name = nameOf(ref)
        held.update { it + name }
        try {
            catchNonCancel({ e -> env.log.info("media_keep_failed", "media_id" to upload.media_id.hex(), cause = e) }) {
                keep(ref, unseal(ref, upload), force = true)
            }
            return submit()
        } finally {
            held.update { it - name }
        }
    }

    private suspend fun sizeLoop() {
        while (true) {
            val kept = withContext(env.dispatchers.io) { mediaDir.listFiles().orEmpty().filter { it.isFile } }
            env.log.info("media_files_size", "files" to kept.size, "bytes" to kept.sumOf { it.length() })
            delay(1.days)
        }
    }

    private suspend fun expiryLoop() {
        val shown = state.map { s -> s.items.values.flatten().minOfOrNull { it.expiresAt } }
        combine(shown, serverClock.offsets, ::Pair).distinctUntilChanged().collectLatest { (next, _) ->
            if (next == null) return@collectLatest
            serverClock.awaitPast(next)
            expiryTicks.update { it + 1 }
        }
    }

    // A local clock that is ahead at start would drop posts that still live, for good.
    private suspend fun dropLoop() {
        serverClock.heard.first { it }
        combine(outbox.state.map { it.nextMediaExpiry() }, serverClock.offsets, ::Pair).distinctUntilChanged().collectLatest { (next, _) ->
            if (next == null) return@collectLatest
            serverClock.awaitPast(next)
            catchNonCancel({ e -> env.log.info("media_expired_not_dropped", cause = e) }) { publisher.dropExpiredMedia() }
        }
    }

    internal fun uploadsOf(box: Outbox): List<UploadView> = box.uploads.filterNot { it.held }.map { u ->
        val id = UploadId(u.id)
        val status = ClientError.NotFound(RoomReason.NOT_FOUND).takeIf { u.rooms.isEmpty() }?.let { UploadStatus.Failed(it) }
            ?: failures.value[id]?.let { UploadStatus.Failed(it) }
            ?: progress.value[id]?.let { UploadStatus.Uploading(it, u.size) }
            ?: UploadStatus.Queued
        UploadView(id, u.kind, u.rooms.map { RoomId(it) }.toSet(), status)
    }

    internal fun itemsNow(elements: RoomElements): Map<RoomId, List<MediaItem>> = itemsOf(
        elements,
        publisher.postedNow(),
        (identity.state.value as? IdentityState.Ready)?.account,
    )

    internal fun pending(ids: Collection<MediaId>): List<MediaId> = ids.filter { it !in files.value && it !in unavailable.value }

    internal suspend fun awaitSettled(ids: Collection<MediaId>) {
        state.first { now -> ids.all { it in now.files || it in now.unavailable } }
    }

    // Live posts per room, newest first: those of other devices as the rooms delivered them, and this device's own.
    private fun itemsOf(delivered: RoomElements, own: Map<String, Pair<Element, Set<RoomId>>>, account: AccountId?): Map<RoomId, List<MediaItem>> {
        val now = serverClock.now()
        val seen = mutableListOf<Copy>()
        val shown = own.values.toList()
        val ownObserved = shown.groupBy { it.first.id }.mapValues { (_, copies) ->
            copies.maxOf { checkNotNull(it.first.observed_at) }
        }
        for ((room, byAccount) in delivered) {
            for ((owner, byDevice) in byAccount) {
                byDevice.values.flatMap { it.values }.filter {
                    val local = ownObserved[it.id]
                    isMedia(it.id) && it.liveAt(now) && (owner != account || local == null || checkNotNull(it.observed_at) > local)
                }.forEach { element ->
                    seen += Copy(room, instantOf(checkNotNull(element.observed_at)), mediaIdOf(element), itemOf(element, owner, now))
                }
            }
        }
        if (account != null) {
            for ((element, audience) in shown) {
                val item = itemOf(element, account, now)
                audience.forEach { room -> seen += Copy(room, instantOf(checkNotNull(element.observed_at)), mediaIdOf(element), item) }
            }
        }
        return seen.groupBy { it.room }.mapValues { (_, entries) ->
            entries.groupBy { it.id }.values.mapNotNull { copies -> copies.maxBy { it.observedAt }.item }
                .sortedWith(compareByDescending<MediaItem> { it.postedAt }.thenBy { it.ref.id.bytes })
        }
    }

    private class Copy(val room: RoomId, val observedAt: Instant, val id: ByteString, val item: MediaItem?)

    private fun mediaIdOf(element: Element): ByteString = element.photo?.media_id ?: element.clip?.media_id ?: ByteString.EMPTY

    private fun itemOf(element: Element, owner: AccountId, now: Instant): MediaItem? {
        val photo = element.photo
        val clip = element.clip
        val (kind, id, key, expires, notify, posted) = when {
            photo != null -> Posted(MediaKind.KIND_PHOTO, photo.media_id, photo.key, photo.expires_at, photo.notify_at, photo.posted_at)
            clip != null -> Posted(MediaKind.KIND_CLIP, clip.media_id, clip.key, clip.expires_at, clip.notify_at, clip.posted_at)
            else -> return null
        }
        val expiresAt = expires?.let(::instantOf) ?: return null
        if (expiresAt <= now || element.isWithdrawn() || id.size == 0) return null
        return MediaItem(MediaRef(MediaId(id), kind, key), owner, posted?.let(::instantOf), expiresAt, notify?.let(::instantOf))
    }

    private data class Posted(
        val kind: MediaKind,
        val id: ByteString,
        val key: ByteString,
        val expires: com.squareup.wire.Instant?,
        val notify: com.squareup.wire.Instant?,
        val posted: com.squareup.wire.Instant?,
    )

    private companion object {
        const val UPLOAD_TOKEN_BYTES = 16
    }
}

private fun prefixOf(element: Element): String = if (element.clip != null) CLIP_PREFIX else PHOTO_PREFIX

private fun Element.withKey(key: ByteString) = copy(clip = clip?.copy(key = key), photo = photo?.copy(key = key))

private fun Element.withNotify(at: WireInstant?) = copy(clip = clip?.copy(notify_at = at), photo = photo?.copy(notify_at = at))

private fun Element.withExpiry(at: WireInstant) = copy(clip = clip?.copy(expires_at = at), photo = photo?.copy(expires_at = at))

private fun Element.withPost(id: ByteString, expires: WireInstant, posted: WireInstant, notify: WireInstant?) = copy(
    clip = clip?.copy(media_id = id, expires_at = expires, posted_at = posted, notify_at = notify),
    photo = photo?.copy(media_id = id, expires_at = expires, posted_at = posted, notify_at = notify),
)
