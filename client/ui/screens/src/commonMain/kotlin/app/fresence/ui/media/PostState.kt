package app.fresence.ui.media

import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.seriesItem
import app.fresence.media.LogError
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaPosting
import app.fresence.model.MediaRef
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.ResolvedElement
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.rooms.CardViewer
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.OwnCardPosts
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.Answer
import app.fresence.uikit.attempt
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.decodeHex
import okio.buffer
import okio.use
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

const val MAX_POSTS = 10
private const val THUMBNAILS_KEPT = 4

private val SEND_FAILURE_HOLD: Duration = 6.seconds
private val CATCH_UP: Duration = 2.seconds

sealed interface PostRequest {
    data object TakePhoto : PostRequest
    data object RecordClip : PostRequest

    // Not a data class: the effects that take a request are keyed by it, the same file shared again would be ignored.
    class Share(val media: TakenMedia, val inTurn: Boolean = media.inLine) : PostRequest
}

// The media menu of a room: own posts, the rooms a new post goes to and the sources of a new one. The room the menu was
// opened in is chosen at the start; a chosen room that leaves the model drops out of the choice.
// The app passes the rooms' MediaFiles: each one replaces the agent's whole fetch queue with what it shows.
class PostState(
    private val agent: MediaPosting,
    val room: RoomId,
    private val clock: Clock,
    sources: PhotoSources?,
    shared: MediaFiles? = null,
    private val logWarn: LogError = { _, _, _ -> },
) : UiViewModel(),
    ClipSender,
    OwnCardPosts {
    private val sources = sources ?: PhotoSources.None
    private var chosen by published(setOf(room))
    private var screen by published(PostScreen())
    private var events by published(emptyList<MediaEvent>())
    override val sendFailure = Answer<ClientError> { SEND_FAILURE_HOLD }
    private var projected by published(project(agent.model.value))
    private var flow = PostFlow()
    private var sentCut by published<VideoFile?>(null)
    private var opening: Job? = null
    private var reading by published(false)
    private var arrivals = 0
    private var share: PostRequest.Share? = null
    private var shareArrival = 0
    private var turnArrival = -1
    var moved: ((event: FlowEvent, old: PostFlow, new: PostFlow) -> Unit)? = null
    private var arrival: Job? = null
    private var session = 0
    private var roomChanges by published(emptyMap<MediaId, RoomsChange>())
    val removals = PostRemovals(::publish, { failures -= it }, ::sendDelete)
    val quickSends = PostQuickSends(::publish, ::announce, ::takeBack)
    private var failures by published(emptyMap<MediaId, PostFailure>())
    private var thumbnails = emptyMap<MediaRef, ImageBitmap>()
    val files = shared ?: MediaFiles(agent, work)

    private val state = MutableStateFlow(derive())
    override val uiState: StateFlow<PostUiState> = state.asStateFlow()
    private var cardViewer: CardViewer? = null
    override val cardActions =
        state.map { it.posts }.distinctUntilChanged().map(::ownActions).stateIn(work, SharingStarted.Eagerly, ownActions(state.value.posts))
    override val removed = state.map { it.removed }.stateIn(work, SharingStarted.Eagerly, emptySet())

    val ui: PostUiState get() = state.value

    private fun <T> published(initial: T) = Published(initial, ::publish)

    private fun publish() {
        state.value = derive()
    }

    fun on(event: PostEvent) = move(event)

    private fun move(event: FlowEvent) {
        val before = flow
        val after = before.on(event)
        if (after == before) return
        flow = after
        moved?.invoke(event, before, after)
        before.send.hold?.takeIf { it !== after.send.hold }?.complete(Unit)
        publish()
    }

    fun closeSend() = move(SendEvent.Closed)

    private fun move(event: ScreenEvent) {
        screen = screen.on(event)
    }

    private fun derive(): PostUiState = projected.withoutDeleting().copy(
        chosen = chosenTargets().mapTo(mutableSetOf()) { it.id },
        screen = screen.shownOver(projected.posts),
        events = events,
        session = session,
        changingRooms = roomChanges.mapValues { it.value.rooms },
        failures = failures.filterKeys { id -> projected.posts.any { it.media == id } },
        flow = flow,
        sentCut = sentCut,
        removal = removals.undoable,
        quickSend = quickSends.undoable,
        removed = removals.hidden.mapTo(mutableSetOf()) { it.bytes.hex() },
        reading = reading,
    )

    private fun chosenTargets() = projected.targets.filter { it.id in chosen && it.ready }

    val photoSources: List<PhotoSource> get() = sources.sources

    private fun PostUiState.withoutDeleting(): PostUiState {
        val gone = posts.count { it.media in removals.hidden }
        return if (gone == 0) this else copy(posts = posts.filter { it.media !in removals.hidden }, count = count - gone)
    }

    init {
        work.launch {
            agent.model.collect {
                projected = project(it)
                removals.keepOnly(projected.posts.mapTo(mutableSetOf()) { row -> row.media })
                move(ScreenEvent.Listed(projected.posts, room))
                roomChanges = roomChanges.filter { (id, change) -> change.sending || projected.roomsOf(id).let { it != null && it != change.rooms } }
            }
        }
    }

    override fun toggle(target: RoomId) {
        if (ui.submitting) return
        val choice = projected.targets.firstOrNull { it.id == target && it.ready } ?: return
        chosen = if (choice.id in chosen) chosen - choice.id else chosen + choice.id
    }

    fun pick(source: PhotoSource) {
        if (!ui.canCapture) return
        expect(Kind.KIND_PHOTO)
        work.launch {
            val path = attempt { sources.pick(source) }.fold({ it }, {
                events += MediaEvent.PickFailed
                null
            })
            if (path == null) abandonExpected() else openNewest { { prepare(LocalFile(path), Kind.KIND_PHOTO) } }
        }
    }

    suspend fun pickMedia(picker: MediaPicker?, maker: ClipMaker?) {
        expect(Kind.KIND_PHOTO)
        val media = attempt { picker?.pick() }.fold({ it }, {
            events += MediaEvent.PickFailed
            null
        })
        if (media == null) abandonExpected() else take(media, maker)
    }

    // False leaves the request with the caller: the menu opens to show why nothing can be posted now.
    // Arrived media needs no ready room to be shown: its send step only has Send disabled.
    fun accept(request: PostRequest, maker: ClipMaker?, record: () -> Unit): Boolean {
        if (ui.stepUp && request.waitsItsTurn()) return false
        if (request is PostRequest.Share && request.media !is TakenMedia.Rejected && !isNewest(request)) return true
        if (request.waitsForAPost()) {
            if (!ui.committed) on(PostEvent.MenuOpened)
            return false
        }
        when (request) {
            PostRequest.TakePhoto -> pick(PhotoSource.CAMERA)
            PostRequest.RecordClip -> record()
            is PostRequest.Share -> {
                take(request.media, maker)
                if (request.inTurn) turnArrival = arrivals
            }
        }
        return true
    }

    private fun isNewest(request: PostRequest.Share): Boolean {
        if (request === share) return request.inTurn || shareArrival == arrivals
        share = request
        opening?.cancel()
        reading = false
        abandonExpected()
        shareArrival = ++arrivals
        return true
    }

    private fun PostRequest.waitsForAPost() = when (this) {
        is PostRequest.Share -> media !is TakenMedia.Rejected && (ui.committed || ui.full)
        PostRequest.TakePhoto, PostRequest.RecordClip -> !ui.canCapture || ui.committed
    }

    private fun PostRequest.waitsItsTurn() = when (this) {
        is PostRequest.Share -> media !is TakenMedia.Rejected && (inTurn || turnArrival == arrivals)
        PostRequest.TakePhoto, PostRequest.RecordClip -> turnArrival == arrivals
    }

    private fun take(media: TakenMedia, maker: ClipMaker?) {
        when (media) {
            is TakenMedia.Photo -> openNewest { { prepare(LocalFile(media.path), Kind.KIND_PHOTO) } }
            is TakenMedia.Video -> if (maker != null) openNewest { openVideo(media.path, maker) }
            is TakenMedia.Rejected -> refuse(ClipAnswer.refused(media.notice))
        }
    }

    private fun openNewest(read: suspend () -> suspend () -> Unit) {
        val arrival = ++arrivals
        opening?.cancel()
        reading = true
        opening = work.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val show = read()
                uiState.first { !it.committed }
                show()
            } finally {
                if (arrival == arrivals) reading = false
            }
        }
    }

    private suspend fun openVideo(file: String, maker: ClipMaker): suspend () -> Unit {
        val opened = attempt { maker.open(file) }
        currentCoroutineContext().ensureActive()
        val video = opened.getOrNull()
        if (video == null) {
            logWarn("video_unreadable", emptyArray(), opened.exceptionOrNull())
            return { refuse(ClipAnswer.VIDEO_UNREADABLE) }
        }
        return { showCut(video) }
    }

    private suspend fun showCut(video: VideoFile) {
        if (ui.full && flow.post.cutting == null) {
            abandonExpected()
            on(PostEvent.MenuOpened)
            // Closing the menu gives up on the video, as it does on a photo waiting there.
            if (!uiState.first { !it.flow.post.menuOpen || !it.full && !it.committed }.flow.post.menuOpen) return
        }
        keepSendFailure()
        on(PostEvent.VideoPicked(video))
        abandonExpected()
    }

    private fun refuse(answer: ClipAnswer) {
        abandonExpected()
        events += MediaEvent.Refused(answer)
    }

    fun expect(kind: MediaKind) {
        if (!ui.canCapture) return
        startSend()
        move(SendEvent.Expected(kind))
    }

    fun prepare(file: LocalFile, kind: MediaKind) = prepare(PendingMedia(file, kind), hold = null)

    private fun prepare(media: PendingMedia, hold: CompletableDeferred<Unit>?) {
        if (ui.submitting) return
        if (flow.send !is SendPhase.Preparing) startSend()
        move(SendEvent.Picked(media, hold))
    }

    fun abandonExpected() = move(SendEvent.Abandoned)

    private fun startSend() {
        session++
        keepSendFailure()
        resetChoice()
    }

    private fun keepSendFailure() {
        val error = sendFailure.value ?: return
        if (flow.send !is SendPhase.Open && flow.post.cutting == null) return
        events += MediaEvent.SendFailed(error)
        sendFailure.clear()
    }

    fun dismissPending() {
        val open = flow.send is SendPhase.Open
        move(SendEvent.Cleared)
        if (open && flow.send == SendPhase.Idle) sendFailure.clear()
    }

    internal fun dismissSend(media: PendingMedia) {
        if ((flow.send as? SendPhase.Open)?.media !== media) return
        move(SendEvent.Dismissed(ui))
        sendFailure.clear()
    }

    suspend fun awaitSend(file: LocalFile, kind: MediaKind) {
        val hold = CompletableDeferred<Unit>()
        prepare(PendingMedia(file, kind), hold)
        if (flow.send.hold !== hold) return
        val closed = work.coroutineContext.job.invokeOnCompletion { hold.complete(Unit) }
        try {
            hold.await()
        } finally {
            closed.dispose()
            move(SendEvent.Released(hold))
        }
    }

    suspend fun sendCut(video: VideoFile, make: suspend (use: suspend (clip: String) -> Unit) -> Unit) {
        sentCut = video
        sendFailure.clear()
        try {
            attempt {
                make { clip ->
                    uiState.first { !it.submitting }
                    if (ui.flow.post.cutting == video) awaitSend(LocalFile(clip), Kind.KIND_CLIP)
                }
            }.onFailure { sendFailure.show(it.asClientError()) }.getOrThrow()
        } finally {
            if (sentCut === video) sentCut = null
        }
    }

    override fun resetChoice() {
        chosen = setOf(room)
        sendFailure.clear()
    }

    fun send() {
        val media = ui.pending ?: return
        if (!ui.canPost || ui.submitting) return
        move(SendEvent.Submitted)
        sendFailure.clear()
        work.launch { transmit(media) }
    }

    override suspend fun deliver(file: LocalFile, kind: MediaKind, cover: ImageBitmap?, quiet: Boolean): UploadId? {
        if (!ui.canPost || ui.submitting) return null
        move(SendEvent.Submitted)
        sendFailure.clear()
        return transmit(PendingMedia(file, kind), cover, quiet)
    }

    private suspend fun transmit(media: PendingMedia, cover: ImageBitmap? = null, quiet: Boolean = false): UploadId? {
        val rooms = ui.chosen
        val names = ui.targets.filter { it.id in rooms }
        val ttl = lifetimeOf(agent.model.value.me?.content?.settings, media.kind).duration
        try {
            val sent = attempt { agent.post(media.file, media.kind, rooms, ttl, notify = !quiet) }
            sent.onSuccess { upload ->
                val event = MediaEvent.Sent(media, names, upload, cover)
                move(SendEvent.Sent(ui))
                move(PostEvent.Arrived(event))
                watchArrival(event)
                if (quiet) quickSends.start(upload)
            }.onFailure { sendFailure.show(it.asClientError()) }
            return sent.getOrNull()
        } finally {
            move(SendEvent.Failed)
        }
    }

    private fun watchArrival(sent: MediaEvent.Sent) {
        arrival?.cancel()
        arrival = work.launch {
            var uploaded = 0f
            val rowOf = { model: AppModel -> model.media.uploads.firstOrNull { it.id == sent.upload } }
            val landed = { model: AppModel ->
                val post = model.media.postIds[sent.upload]
                post != null && model.media.items.values.any { items -> items.any { it.ref.id == post } }
            }
            // The model lags the return of post(): neither the row nor the post says nothing yet.
            val shown = withTimeoutOrNull(CATCH_UP) { agent.model.first { rowOf(it) != null || landed(it) } }
            val posted = shown != null && run {
                val left = agent.model
                    .onEach { model -> (rowOf(model)?.status as? UploadStatus.Uploading)?.let { uploaded = it.sent.toFloat() / it.total.coerceAtLeast(1) } }
                    .first { landed(it) || rowOf(it).let { row -> row == null || row.status is UploadStatus.Failed } }
                landed(left) || rowOf(left) == null && withTimeoutOrNull(CATCH_UP) { agent.model.first(landed) } != null
            }
            move(if (posted) PostEvent.Landed(uploaded) else PostEvent.ArrivalFinished)
        }
    }

    fun togglePosted(media: MediaId, room: RoomId) {
        if (roomChanges[media]?.sending == true) return
        val row = ui.posts.firstOrNull { it.media == media } ?: return
        val target = ui.targets.firstOrNull { it.id == room && it.ready } ?: return
        val rooms = roomChanges[media]?.rooms?.toMutableSet() ?: row.rooms.mapTo(mutableSetOf()) { it.id }
        if (room in rooms && rooms.size == 1) {
            move(ScreenEvent.LastRoomAsked(LastRoom(media, target)))
        } else {
            if (!rooms.remove(room)) rooms.add(room)
            setRooms(media, rooms)
        }
    }

    fun dismissLastRoom() = move(ScreenEvent.LastRoomClosed)

    fun confirmLastRoom(request: LastRoom? = ui.lastRoom) {
        request ?: return
        if (ui.posts.firstOrNull { it.media == request.media }?.rooms?.singleOrNull()?.id != request.room.id) return
        move(ScreenEvent.LastRoomClosed)
        delete(request.media)
    }

    private fun setRooms(media: MediaId, rooms: Set<RoomId>) {
        roomChanges += media to RoomsChange(rooms, sending = true)
        failures -= media
        work.launch {
            val sent = attempt { agent.setMediaRooms(media, rooms) }
            roomChanges[media]?.let { roomChanges += media to it.copy(sending = false) }
            sent.onFailure { failed(media, PostFailure(PostAct.ROOMS, it.asClientError(), rooms)) }
            if (sent.isSuccess) withTimeoutOrNull(CATCH_UP) { agent.model.first { project(it).roomsOf(media).let { now -> now == null || now == rooms } } }
            if (roomChanges[media] == RoomsChange(rooms, sending = false)) roomChanges -= media
        }
    }

    private fun PostUiState.roomsOf(media: MediaId): Set<RoomId>? = posts.firstOrNull { it.media == media }?.rooms?.mapTo(mutableSetOf()) { it.id }

    fun view(media: MediaId, onCard: Boolean = false) {
        if (ui.posts.none { it.media == media }) return
        move(ScreenEvent.Viewed(media, ui.posts.seriesOf(media, room), onCard))
    }

    override fun viewOnCard(post: String, viewer: CardViewer) {
        view(MediaId(post.decodeHex()), onCard = true)
        cardViewer = viewer
    }

    override fun closeViewer() {
        failures = emptyMap()
        cardViewer = null
        val waiting = screen.pendingDelete
        move(ScreenEvent.ViewerClosed)
        waiting?.let(::delete)
    }

    fun viewerGone(media: MediaId) {
        if (screen.viewer?.media == media && screen.pendingDelete != null) closeViewer()
    }

    override fun onClose() {
        closeViewer()
        removals.finish()
        quickSends.finish()
    }

    // Both outlive the screen that offered Undo, so a closing scope must not drop them.
    private fun announce(upload: UploadId) {
        work.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { attempt { agent.notifyUpload(upload) } } }
    }

    private fun takeBack(upload: UploadId) {
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                attempt { agent.cancelUpload(upload) }.onFailure { events += MediaEvent.SendFailed(it.asClientError()) }
            }
        }
    }

    fun viewerItem(row: PostRow): SeriesItem? = ownItem(agent.model.value, row.media, row.postedAt, files.file(row.media.bytes.hex()))

    private fun ownItem(model: AppModel, media: MediaId, postedAt: Instant?, file: String?): SeriesItem? {
        val account = model.me?.account ?: return null
        val entry = model.cards.values.flatMap { it[account]?.elements.orEmpty().entries }
            .firstNotNullOfOrNull { (device, elements) ->
                elements.values.firstOrNull { (it.photo?.media_id ?: it.clip?.media_id) == media.bytes }?.let { device to it }
            } ?: return null
        return ResolvedElement(entry.first, entry.second, postedAt ?: clock.now(), false).seriesItem(file)
    }

    fun notify(media: MediaId) {
        failures -= media
        work.launch { attempt { agent.notifyMedia(media) }.onFailure { failed(media, PostFailure(PostAct.NOTIFY, it.asClientError())) } }
    }

    fun delete(media: MediaId) {
        if (media in removals.hidden || screen.pendingDelete == media) return
        if (screen.viewer?.showsOnly(media, ui.posts, cardViewer) == true) {
            move(ScreenEvent.DeleteLeftForClose(media))
            cardViewer?.close()
            return
        }
        projected.posts.firstOrNull { it.media == media }?.let { removals.start(media, it.kind) }
    }

    fun deleteAgain(media: MediaId) {
        if (projected.posts.any { it.media == media }) removals.again(media)
    }

    private fun sendDelete(media: MediaId) {
        // Leaving the room closes this ViewModel: the delete the person asked for starts at once and is not cancelled with it.
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                attempt { agent.deleteMedia(media) }.onFailure {
                    removals.refused(media)
                    failed(media, PostFailure(PostAct.DELETE, it.asClientError()))
                    events += MediaEvent.DeleteFailed(media, it.asClientError())
                }
            }
        }
    }

    fun retry(media: MediaId) {
        val failure = failures[media] ?: return
        when (failure.act) {
            PostAct.NOTIFY -> notify(media)
            PostAct.DELETE -> deleteAgain(media)
            PostAct.ROOMS -> setRooms(media, failure.rooms)
        }
    }

    private fun failed(media: MediaId, failure: PostFailure) {
        failures += media to failure
    }

    fun consumed(event: MediaEvent) {
        events -= event
    }

    fun cachedThumbnail(ref: MediaRef): ImageBitmap? = thumbnails[ref]

    suspend fun thumbnail(ref: MediaRef): ImageBitmap? {
        if (ref.kind != Kind.KIND_PHOTO) return null
        thumbnails[ref]?.let { return it }
        val bitmap = attempt {
            agent.openMedia(ref).source.use { sources.decode(it.buffer()) }
        }.getOrNull()
        if (bitmap != null) thumbnails = (thumbnails + (ref to bitmap)).entries.toList().takeLast(THUMBNAILS_KEPT).associate { it.key to it.value }
        return bitmap
    }

    private fun project(model: AppModel): PostUiState {
        val me = model.me ?: return PostUiState()
        val choices = model.rooms.associate { view -> view.id to RoomChoice(view.id, view.name.value, ready = !view.joining && !view.updateNeeded) }
        val now = clock.now()
        val awaitingSpace = model.pending.filter { it.state is PendingState.Held }.mapNotNull { (it.target as? PendingTarget.Media)?.id }.toSet()
        val posts = model.media.items.flatMap { (room, items) -> items.filter { it.owner == me.account }.map { room to it } }
            .groupBy { (_, item) -> item.ref.id }
            .mapNotNull { (id, entries) ->
                val item = entries.first().second
                if (item.expiresAt <= now) return@mapNotNull null
                val rooms = model.rooms.mapNotNull { view -> choices[view.id]?.takeIf { entries.any { (room, _) -> room == view.id } } }
                val notified = id !in awaitingSpace && entries.any { it.second.notifyAt != null }
                val clip = (ownItem(model, id, item.postedAt, file = null) as? SeriesItem.Reel)?.post
                PostRow(id, item.ref, rooms, item.postedAt, item.expiresAt, notified, awaitsSpace = id in awaitingSpace, clip = clip)
            }
            .sortedWith(compareBy<PostRow> { it.postedAt ?: it.expiresAt }.thenBy { it.media.bytes })
        val sending = model.media.uploads.count { it.status !is UploadStatus.Failed }
        return PostUiState(posts = posts, targets = choices.values.toList(), count = posts.size + sending)
    }
}

private data class RoomsChange(val rooms: Set<RoomId>, val sending: Boolean)
