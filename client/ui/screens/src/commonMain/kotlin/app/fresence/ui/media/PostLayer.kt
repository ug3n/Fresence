@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.Registers
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesOrder
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.TileSeries
import app.fresence.model.MediaId
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.model.PersonUi
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.media_deleted_clip
import app.fresence.ui.resources.media_deleted_photo
import app.fresence.ui.resources.settings_failed_deleted
import app.fresence.ui.room.ClipFabLift
import app.fresence.ui.room.FabOutboxMark
import app.fresence.ui.room.LocalRoomSwipe
import app.fresence.ui.room.MediaMenuShell
import app.fresence.ui.room.PhotoFab
import app.fresence.ui.room.RoomSwipe
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipFromVideoScreen
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.FabMargin
import app.fresence.ui.room.hiddenWhileHinting
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.ui.rooms.rememberOwnerEntry
import app.fresence.ui.shortReason
import app.fresence.uikit.Answer
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.Runner
import app.fresence.uikit.describe
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingWithoutKeyboard
import fresence.media.v1.Kind
import okio.ByteString.Companion.decodeHex
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import app.fresence.uikit.resources.Res as KitRes

private object SamePending : SnapshotMutationPolicy<PostUiState> {
    override fun equivalent(a: PostUiState, b: PostUiState) = a.pending === b.pending && a == b
}

@Composable
fun BoxScope.PostLayer(
    post: PostState,
    outbox: OutboxState,
    clips: ClipRecorderState?,
    platform: Platform,
    desktop: Boolean,
    modifier: Modifier = Modifier,
    request: PostRequest? = null,
    onRequestHandle: () -> Unit = {},
    owner: PersonUi? = null,
    connection: ConnectionPanelHost? = null,
) {
    val runner = LocalRunner.current
    val share = rememberMediaShare(platform.mediaShare)
    val ownerEntry = owner?.let { rememberOwnerEntry(it) }
    fun send(event: PostEvent) = post.on(event)
    DisposableEffect(post) { onDispose(post::closeSend) }
    var fabBounds by remember { mutableStateOf<Rect?>(null) }
    val maker = platform.clipMaker
    val lift = if (clips != null) ClipFabLift else 0.dp
    val bottom = WindowInsets.safeDrawingWithoutKeyboard.asPaddingValues().calculateBottomPadding()
    val posted = post.uiState.collectAsStateWithLifecycle()
    val ui by remember(post) { derivedStateOf(SamePending) { posted.value.let { if (it.pending == null) it.copy(chosen = emptySet()) else it } } }
    val phase = ui.flow.post
    val viewing = rememberPostViewing(post, ui, share, ownerEntry)
    val closesForDelete = ui.deleteAfterViewer != null
    LaunchedEffect(closesForDelete, viewing) { if (closesForDelete) viewing?.close() }
    val ownAnswer = remember { Answer<ClipAnswer> { it.hold } }
    val fabAnswer = clips?.control?.answer ?: ownAnswer

    fun pickMedia(picker: MediaPicker?) = runner.run("pick_media", { post.pickMedia(picker, maker) })

    fun toggleMenu() {
        send(PostEvent.MenuToggled)
        if (!post.ui.flow.post.menuOpen) onRequestHandle()
    }

    fun stepBack() = when {
        post.ui.askingDelete != null -> post.keepPost()
        post.ui.sheet != null -> post.closeSheet()
        post.ui.postsOpen -> post.closePosts()
        else -> toggleMenu()
    }

    val handled by rememberUpdatedState(onRequestHandle)
    val cutting = phase.cutting
    LaunchedEffect(request, post, ui.canCapture, ui.committed, cutting) { if (request != null && post.accept(request, maker) { clips?.start() }) handled() }
    PostEvents(post, clips, fabAnswer)

    val dip = LocalRoomSwipe.current?.fabDip
    val dipRoom = with(LocalDensity.current) { (FabMargin + lift).toPx() }
    if (dip != null) SideEffect { dip.room = dipRoom }
    Box(modifier.align(Alignment.BottomCenter).offset { IntOffset(0, dip?.value?.roundToInt() ?: 0) }.padding(bottom = bottom + FabMargin + lift)) {
        NoticeAnchor {
            AnimatedVisibility(!hidesFab(LocalRoomSwipe.current, LocalMediaScreen.current), enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                val hinting = LocalRoomSwipe.current?.takeIf { clips != null }
                val hidden = (if (hinting != null) Modifier.hiddenWhileHinting(hinting) else Modifier).alpha(if (phase.cutting != null) 0f else 1f)
                if (hinting != null && clips != null) SideEffect { hinting.fabCamera = clips.control.camera }
                if (dip != null) DisposableEffect(dip) { onDispose { dip.homeTop = Float.NaN } }
                Box(
                    hidden.onGloballyPositioned {
                        fabBounds = it.boundsInRoot()
                        hinting?.fabWidth = it.size.width
                        dip?.homeTop = it.boundsInRoot().top - dip.value
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val sending by outbox.uiState.collectAsStateWithLifecycle()
                    if (clips != null) {
                        val busy = sending.underWay || phase.arriving
                        ClipFab(clips.recorder, clips.control, menuOpen = phase.menuOpen, onTap = { toggleMenu() }, sending = busy)
                    } else {
                        PhotoFab(fabAnswer, onClick = { toggleMenu() })
                    }
                    val clipLanding = clips?.control?.gesture?.stage == ClipStage.SENT
                    val flying = phase.arrival as? ArrivalPhase.Flying
                    flying?.takeIf { ui.send !is SendPhase.Closing && !clipLanding }?.let {
                        key(it.sent) {
                            ArrivalFab(
                                it.sent,
                                it.stage.shown,
                                it.stage == ArrivalStage.LEAVING,
                                Modifier.matchParentSize(),
                                flown = !desktop,
                                cover = it.sent.cover,
                                uploaded = { outbox.ring.takeOver(it.sent.upload, it.uploaded) },
                            )
                        }
                    }
                    FabOutboxMark(sending.underWay, sending.sendingProgress, sending.held, Modifier.matchParentSize(), sending.ringUpload, outbox.ring)
                }
            }
        }
    }
    val dipped = with(LocalDensity.current) { (dip?.value ?: 0f).toDp() }
    MediaMenuShell(
        phase.menuOpen,
        fabTop = bottom + FabMargin + lift + ClipFabSize - dipped,
        onDismiss = { stepBack() },
    ) {
        DisposableEffect(post) { onDispose(post::closePosts) }
        PostMenuContent(
            post,
            outbox,
            viewing = viewing,
            onSource = { source ->
                val picker = platform.mediaPicker.takeIf { source != PhotoSource.CAMERA && maker != null }
                if (picker != null) pickMedia(picker) else post.pick(source)
            },
            onOpenConnection = connection?.let { host ->
                {
                    send(PostEvent.MenuClosed)
                    host.open = true
                }
            },
        )
    }
    BackHandler(phase.menuOpen && (ui.sheet != null || ui.postsOpen), onBack = { stepBack() })
    LastRoomConfirm(post)
    viewing?.Registers()
    clips?.let { state -> ClipOverlay(state.recorder, state.control, post) }
    SendLayer(post, ui, desktop, fabBounds, controlsBottom = bottom + FabMargin + lift)
    if (cutting != null && maker != null) {
        ClipFromVideoScreen(
            post = { post.sendCut(cutting, it) },
            maker = maker,
            video = cutting,
            onPickAgain = { pickMedia(platform.mediaPicker) },
            onDismiss = { send(PostEvent.VideoClosed) },
            canSend = ui.canCapture,
            ownLayer = desktop,
        )
    }
    (phase.arrival as? ArrivalPhase.Flying)?.let { flying ->
        key(flying.sent) {
            PostArrival(flying.sent, fabBounds, flying.stage, phase.menuOpen, { send(PostEvent.Staged(it)) }) { send(PostEvent.ArrivalFinished) }
        }
    }
}

internal fun PostState.ownActions(rows: List<PostRow>): OwnPostActions {
    val rowOf = rows.associateBy { it.media.bytes.hex() }
    return OwnPostActions(
        notified = { rowOf[it.id]?.notified == true },
        notify = { rowOf[it.id]?.let { row -> notify(row.media) } },
        delete = { rowOf[it.id]?.let { row -> delete(row.media) } },
        rooms = { ViewerRooms(this, it.id) },
    )
}

@Composable
private fun rememberPostViewing(post: PostState, ui: PostUiState, share: ShareAction?, owner: PostRingEntry?): MediaViewing? {
    val id = ui.viewing ?: return null
    DisposableEffect(post, id) { onDispose { post.viewerGone(id) } }
    val members = ui.posts.filter { it.media in ui.viewingSeries }
    members.forEach { key(it.media) { PostMediaFile(post, it) } }
    val items = members.mapNotNull(post::viewerItem).sortedWith(SeriesOrder)
    val opened = id.bytes.hex()
    val openedUnresolved = members.any { it.media == id } && items.none { it.id == opened }
    if (openedUnresolved || items.isEmpty()) return null
    val actions = post.ownActions(members)
    val series = TileSeries(items, seen = items.mapTo(HashSet()) { it.id }, own = true, onShare = share, ownActions = actions, owner = owner)
    val viewing = rememberMediaViewing(series, opened, DpSize(PostedHeroHeight, PostedHeroHeight), post::closeViewer) ?: return null
    val shown = viewing.current.id
    LaunchedEffect(post, shown) {
        val sheet = post.ui.sheet ?: return@LaunchedEffect
        if (sheet.media.bytes.hex() != shown) post.open(MediaId(shown.decodeHex()))
    }
    return viewing
}

// A clip recorded in the room has no pending media here: its own screen plays the outcome.
private fun sendOutcome(post: PostState, ui: PostUiState): Haptic? {
    val sent = ui.send as? SendPhase.Closing
    if (sent != null) return if (sent.media.kind == Kind.KIND_CLIP) Haptic.CLIP_SENT else Haptic.SENT
    return Haptic.SEND_FAILED.takeIf { ui.pending != null && post.sendFailure.value != null }
}

// One call site for the open and the closing sheet: a second one would enter anew before it hides.
@Composable
private fun BoxScope.SendLayer(post: PostState, ui: PostUiState, desktop: Boolean, fabBounds: Rect?, controlsBottom: Dp) {
    HapticOnChange(sendOutcome(post, ui))
    val shown = ui.send.shownIn(ui) ?: return
    if (desktop) {
        SendSheet(post, shown, desktop, onClose = post::closeSend)
    } else {
        key(shown.session) {
            SendStep(
                post,
                shown,
                fabBounds,
                controlsBottom = controlsBottom,
                onDismiss = { shown.pending?.let(post::dismissSend) },
                onClose = post::closeSend,
            )
        }
    }
}

@Composable
private fun PostEvents(post: PostState, clips: ClipRecorderState?, fabAnswer: Answer<ClipAnswer>) {
    val posted by post.uiState.collectAsStateWithLifecycle()
    val say = rememberSay(post, fabAnswer)
    val runner = LocalRunner.current
    posted.events.firstOrNull()?.let { event ->
        LaunchedEffect(posted.events) {
            when (event) {
                MediaEvent.PickFailed -> say(ClipAnswer.PICK_FAILED)
                is MediaEvent.Refused -> say(event.answer)
                is MediaEvent.SendFailed -> runner.tell(describe(event.error), NoticeKind.ERROR, 6.seconds)
                is MediaEvent.DeleteFailed -> runner.offerDelete(post, event)
                is MediaEvent.Sent -> Unit
            }
            post.consumed(event)
        }
    }
    if (clips != null) ClipEvents(post, clips)
    DisposableEffect(post) {
        post.removals.offerUndo(true)
        onDispose { post.removals.offerUndo(false) }
    }
    posted.removal?.let { RemovalUndo(post, it) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { post.removals.finish() }
}

@Composable
private fun RemovalUndo(post: PostState, removal: Removal) {
    val notices = LocalRunner.current.notices
    LaunchedEffect(post, removal) {
        try {
            val deleted = loadString(if (removal.kind == Kind.KIND_CLIP) Res.string.media_deleted_clip else Res.string.media_deleted_photo)
            val answer = notices.show(Notice(deleted, loadString(Res.string.action_undo), window = UNDO_WINDOW))
            if (answer == NoticeResult.ACTION) post.removals.undo(removal)
        } finally {
            post.removals.finish(removal)
        }
    }
}

private suspend fun Runner.offerDelete(post: PostState, failed: MediaEvent.DeleteFailed) {
    val text = loadString(Res.string.settings_failed_deleted, loadString(failed.error.shortReason()))
    offer(text, loadString(KitRes.string.action_retry), NoticeKind.ERROR) {
        if (post.ui.posts.any { it.media == failed.media }) post.deleteAgain(failed.media)
    }
}

@Composable
private fun ClipEvents(post: PostState, clips: ClipRecorderState) {
    val recorded by clips.uiState.collectAsStateWithLifecycle()
    val say = rememberSay(post, clips.control.answer)
    recorded.events.firstOrNull()?.let { event ->
        LaunchedEffect(recorded.events) {
            say(if (event == ClipEvent.PermissionDenied) ClipAnswer.DENIED else ClipAnswer.FAILED)
            clips.consumed(event)
        }
    }
}

private fun hidesFab(swipe: RoomSwipe?, screen: MediaScreen?): Boolean = swipe?.fabHidden == true || screen?.unfolded == true

@Composable
private fun rememberSay(post: PostState, button: Answer<ClipAnswer>): suspend (ClipAnswer) -> Unit {
    val runner = LocalRunner.current
    val swipe = LocalRoomSwipe.current
    val screen = LocalMediaScreen.current
    val page = LocalPageBack.current
    val layers = page.layers
    val pageCovered = !page.enabled
    return remember(post, button, runner, swipe, screen, layers, pageCovered) {
        { answer ->
            val covered = pageCovered || hidesFab(swipe, screen) || layers?.any == true
            if (covered || post.ui.flow.post.cutting != null || post.ui.send.pending != null) {
                runner.tell(loadString(answer.text), NoticeKind.ERROR, answer.hold)
            } else {
                button.show(answer)
            }
        }
    }
}
