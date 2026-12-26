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
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.SendChoice
import app.fresence.ui.room.lifetimeOf
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.asClientError
import app.fresence.uikit.Answer
import app.fresence.uikit.attempt
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.buffer
import okio.use
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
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
    class Share(val media: TakenMedia) : PostRequest
}

sealed interface MediaEvent {
    data object PickFailed : MediaEvent

    // Not a data class: the effect that shows an event is keyed by it, an equal second refusal would stay unconsumed.
    class Refused(val answer: ClipAnswer) : MediaEvent

    data class Sent(
        val media: PendingMedia,
        val rooms: List<RoomChoice>,
        val notify: Boolean,
        val upload: UploadId,
        val postsBefore: Set<MediaId> = emptySet(),
    ) : MediaEvent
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
) : SendChoice {
    val postsOpen: Boolean get() = screen.page.inPosts
    val askingDelete: MediaId? get() = screen.detail?.takeIf { it.asking }?.media
    val lastRoom: LastRoom? get() = (screen.cover as? PostCover.LastRoomAsked)?.request
    val viewing: MediaId? get() = screen.viewer?.media
    val deleteAfterViewer: MediaId? get() = screen.pendingDelete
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

// The media menu of a room: own posts, the rooms a new post goes to and the sources of a new one. The room the menu was
// opened in is chosen at the start; a chosen room that leaves the model drops out of the choice.
// The app passes the rooms' MediaFiles: each one replaces the agent's whole fetch queue with what it shows.
class PostState(
    private val agent: MediaPosting,
    val room: RoomId,
    private val clock: Clock,
    private val sources: PhotoSources?,
    shared: MediaFiles? = null,
    private val logWarn: LogError = { _, _, _ -> },
) : UiViewModel(),
    ClipSender {
    private var chosen by published(setOf(room))
    private var screen by published(PostScreen())
    private var events by published(emptyList<MediaEvent>())
    override val sendFailure = Answer<ClientError> { SEND_FAILURE_HOLD }
    private var projected by published(project(agent.model.value))
    private var flow = PostFlow()
    var moved: ((event: FlowEvent, old: PostFlow, new: PostFlow) -> Unit)? = null
    private var arrival: Job? = null
    private var session = 0
    private var notify by published(false)
    private var roomChanges by published(emptyMap<MediaId, RoomsChange>())
    private var deleting by published(emptySet<MediaId>())
    private var failures by published(emptyMap<MediaId, PostFailure>())
    private var thumbnails = emptyMap<MediaRef, ImageBitmap>()
    val files = shared ?: MediaFiles(agent, work)

    private val state = MutableStateFlow(derive())
    override val uiState: StateFlow<PostUiState> = state.asStateFlow()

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
        screen = screen.shownOver(projected.posts, deleting),
        events = events,
        session = session,
        notify = notify,
        changingRooms = roomChanges.mapValues { it.value.rooms },
        failures = failures.filterKeys { id -> projected.posts.any { it.media == id } },
        flow = flow,
    )

    private fun chosenTargets() = projected.targets.filter { it.id in chosen && it.ready }

    val photoSources: List<PhotoSource> get() = sources?.sources.orEmpty()

    private fun PostUiState.withoutDeleting(): PostUiState {
        val gone = posts.count { it.media in deleting }
        return if (gone == 0) this else copy(posts = posts.filter { it.media !in deleting }, count = count - gone)
    }

    init {
        work.launch {
            agent.model.collect {
                projected = project(it)
                deleting = deleting.filterTo(mutableSetOf()) { id -> projected.posts.any { it.media == id } }
                move(ScreenEvent.Listed(projected.posts.mapTo(mutableSetOf()) { it.media }))
                roomChanges = roomChanges.filter { (id, change) -> change.sending || projected.roomsOf(id).let { it != null && it != change.rooms } }
            }
        }
    }

    override fun toggle(target: RoomId) {
        if (ui.submitting) return
        val choice = projected.targets.firstOrNull { it.id == target && it.ready } ?: return
        chosen = if (choice.id in chosen) chosen - choice.id else chosen + choice.id
    }

    fun open(media: MediaId) {
        if (projected.posts.none { it.media == media }) return
        move(ScreenEvent.PostOpened(media))
    }

    fun askDelete(media: MediaId) = move(ScreenEvent.DeleteAsked(media))

    fun keepPost() = move(ScreenEvent.PostKept)

    fun openPosts() = move(ScreenEvent.PostsOpened)

    fun closePosts() {
        move(ScreenEvent.PostsClosed)
        failures = emptyMap()
    }

    fun closeSheet() = move(ScreenEvent.PostClosed)

    fun pick(source: PhotoSource) {
        val sources = sources ?: return
        if (!ui.canCapture) return
        expect(Kind.KIND_PHOTO)
        work.launch {
            val path = attempt { sources.pick(source) }.fold({ it }, {
                events += MediaEvent.PickFailed
                null
            })
            if (path == null) abandonExpected() else prepare(LocalFile(path), Kind.KIND_PHOTO)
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
        val waits = when (request) {
            is PostRequest.Share -> request.media !is TakenMedia.Rejected && (ui.submitting || ui.full)
            PostRequest.TakePhoto, PostRequest.RecordClip -> !ui.canCapture
        }
        if (waits) {
            if (!ui.submitting) on(PostEvent.MenuOpened)
            return false
        }
        when (request) {
            PostRequest.TakePhoto -> pick(PhotoSource.CAMERA)
            PostRequest.RecordClip -> record()
            is PostRequest.Share -> take(request.media, maker)
        }
        return true
    }

    private fun take(media: TakenMedia, maker: ClipMaker?) {
        when (media) {
            is TakenMedia.Photo -> prepare(LocalFile(media.path), Kind.KIND_PHOTO)
            is TakenMedia.Video -> if (maker != null) work.launch { openVideo(media.path, maker) }
            is TakenMedia.Rejected -> refuse(ClipAnswer.refused(media.notice))
        }
    }

    private suspend fun openVideo(file: String, maker: ClipMaker) {
        val opened = attempt { maker.open(file) }
        val video = opened.getOrNull()
        if (video == null) {
            logWarn("video_unreadable", emptyArray(), opened.exceptionOrNull())
            return refuse(ClipAnswer.VIDEO_UNREADABLE)
        }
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
        resetChoice()
        move(ScreenEvent.PostsClosed)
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
        try {
            hold.await()
        } finally {
            move(SendEvent.Released(hold))
        }
    }

    suspend fun sendCut(clip: String) {
        on(PostEvent.VideoClosed)
        awaitSend(LocalFile(clip), Kind.KIND_CLIP)
    }

    override fun toggleNotify() {
        if (!ui.submitting) notify = !notify
    }

    override fun resetChoice() {
        chosen = setOf(room)
        notify = false
        sendFailure.clear()
    }

    fun send() {
        val media = ui.pending ?: return
        if (!ui.canPost || ui.submitting) return
        move(SendEvent.Submitted)
        sendFailure.clear()
        work.launch { transmit(media) }
    }

    override suspend fun deliver(file: LocalFile, kind: MediaKind): Boolean {
        if (!ui.canPost || ui.submitting) return false
        move(SendEvent.Submitted)
        sendFailure.clear()
        return transmit(PendingMedia(file, kind))
    }

    private suspend fun transmit(media: PendingMedia): Boolean {
        val rooms = ui.chosen
        val names = ui.targets.filter { it.id in rooms }
        val announce = notify
        val postsBefore = ownPosts(agent.model.value, rooms)
        try {
            val sent = attempt { agent.post(media.file, media.kind, rooms, lifetimeOf(agent.model.value.me?.content?.settings, media.kind).duration, announce) }
            sent.onSuccess { upload ->
                val event = MediaEvent.Sent(media, names, announce, upload, postsBefore)
                move(SendEvent.Sent(ui))
                move(PostEvent.Arrived(event))
                watchArrival(event)
            }.onFailure { sendFailure.show(it.asClientError()) }
            return sent.isSuccess
        } finally {
            move(SendEvent.Failed)
        }
    }

    private fun watchArrival(sent: MediaEvent.Sent) {
        arrival?.cancel()
        arrival = work.launch {
            var uploaded = 0f
            val rooms = sent.rooms.mapTo(mutableSetOf()) { it.id }
            val rowOf = { model: AppModel -> model.media.uploads.firstOrNull { it.id == sent.upload } }
            val shows = { model: AppModel -> (ownPosts(model, rooms) - sent.postsBefore).isNotEmpty() }
            val queued = withTimeoutOrNull(CATCH_UP) { agent.model.first { rowOf(it) != null || shows(it) } }
            val posted = when {
                queued == null -> false
                shows(queued) -> true
                else -> {
                    val left = agent.model.map(rowOf)
                        .onEach { row -> (row?.status as? UploadStatus.Uploading)?.let { uploaded = it.sent.toFloat() / it.total.coerceAtLeast(1) } }
                        .first { it == null || it.status is UploadStatus.Failed }
                    left == null && withTimeoutOrNull(CATCH_UP) { agent.model.first(shows) } != null
                }
            }
            move(if (posted) PostEvent.Landed(uploaded) else PostEvent.ArrivalFinished)
        }
    }

    private fun ownPosts(model: AppModel, rooms: Set<RoomId>): Set<MediaId> {
        val me = model.me?.account ?: return emptySet()
        return rooms.flatMapTo(mutableSetOf()) { room -> model.media.items[room].orEmpty().filter { it.owner == me }.map { it.ref.id } }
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
        backToListWithout(request.media)
        setRooms(request.media, emptySet())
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

    fun view(media: MediaId) {
        if (ui.posts.none { it.media == media }) return
        move(ScreenEvent.Viewed(media))
    }

    fun closeViewer() {
        val waiting = screen.pendingDelete
        move(ScreenEvent.ViewerClosed)
        waiting?.let(::delete)
    }

    fun viewerGone(media: MediaId) {
        if (screen.pendingDelete == media) closeViewer()
    }

    override fun onClose() = closeViewer()

    fun viewerItem(row: PostRow): SeriesItem? {
        val model = agent.model.value
        val account = model.me?.account ?: return null
        val entry = model.cards.values.flatMap { it[account]?.elements.orEmpty().entries }
            .firstNotNullOfOrNull { (device, elements) ->
                elements.values.firstOrNull { (it.photo?.media_id ?: it.clip?.media_id) == row.media.bytes }?.let { device to it }
            } ?: return null
        return ResolvedElement(entry.first, entry.second, row.postedAt ?: clock.now(), false).seriesItem(files.file(row.media.bytes.hex()))
    }

    fun notify(media: MediaId) {
        failures -= media
        work.launch { attempt { agent.notifyMedia(media) }.onFailure { failed(media, PostFailure(PostAct.NOTIFY, it.asClientError())) } }
    }

    fun delete(media: MediaId) {
        if (media in deleting || screen.pendingDelete == media) return
        if (screen.viewer?.media == media) {
            move(ScreenEvent.DeleteLeftForClose)
            return
        }
        deleting += media
        failures -= media
        move(ScreenEvent.PostClosed)
        if (ui.posts.isEmpty()) move(ScreenEvent.PostsClosed)
        // Leaving the room closes this ViewModel: the delete the person asked for starts at once and is not cancelled with it.
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                attempt { agent.deleteMedia(media) }.onFailure {
                    deleting -= media
                    move(ScreenEvent.DeleteFailed)
                    failed(media, PostFailure(PostAct.DELETE, it.asClientError()))
                }
            }
        }
    }

    fun retry(media: MediaId) {
        val failure = failures[media] ?: return
        when (failure.act) {
            PostAct.NOTIFY -> notify(media)
            PostAct.DELETE -> delete(media)
            PostAct.ROOMS -> setRooms(media, failure.rooms)
        }
    }

    private fun failed(media: MediaId, failure: PostFailure) {
        failures += media to failure
    }

    private fun backToListWithout(media: MediaId) {
        move(ScreenEvent.PostClosed)
        if (projected.posts.none { it.media != media }) move(ScreenEvent.PostsClosed)
    }

    fun consumed(event: MediaEvent) {
        events -= event
    }

    fun cachedThumbnail(ref: MediaRef): ImageBitmap? = thumbnails[ref]

    suspend fun thumbnail(ref: MediaRef): ImageBitmap? {
        if (ref.kind != Kind.KIND_PHOTO) return null
        thumbnails[ref]?.let { return it }
        val bitmap = attempt {
            agent.openMedia(ref).source.use { source ->
                val bytes = source.buffer().readByteArray()
                sources?.decode(bytes) ?: bytes.decodeToImageBitmap()
            }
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
                val notified = entries.any { it.second.notifyAt != null }
                PostRow(id, item.ref, rooms, item.postedAt, item.expiresAt, notified, awaitsSpace = id in awaitingSpace)
            }
            .sortedWith(compareBy<PostRow> { it.expiresAt }.thenBy { it.media.bytes })
        val sending = model.media.uploads.count { it.status !is UploadStatus.Failed }
        return PostUiState(posts = posts, targets = choices.values.toList(), count = posts.size + sending)
    }
}

private data class RoomsChange(val rooms: Set<RoomId>, val sending: Boolean)

private class Published<T>(private var value: T, private val publish: () -> Unit) : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        publish()
    }
}
