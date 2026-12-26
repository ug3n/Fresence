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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.fresence.ui.room.ClipFabLift
import app.fresence.ui.room.FabOutboxMark
import app.fresence.ui.room.LocalRoomSwipe
import app.fresence.ui.room.MediaMenuShell
import app.fresence.ui.room.PhotoFab
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipFromVideoScreen
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.FabMargin
import app.fresence.ui.room.hiddenWhileHinting
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.ui.rooms.rememberOwnerEntry
import app.fresence.uikit.Answer
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.describe
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingWithoutKeyboard
import fresence.media.v1.Kind
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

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
    LaunchedEffect(closesForDelete, viewing?.media) { if (closesForDelete) viewing?.media?.close() }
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
            AnimatedVisibility(LocalRoomSwipe.current?.fabHidden != true, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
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
                    val arrivalCover = flying?.let { claimedCover(post, it.sent, clips?.control) }
                    clips?.control?.landedCover?.takeIf { flying == null && !clipLanding }?.let { LandedCover(it) }
                    flying?.takeIf { ui.send !is SendPhase.Closing && !clipLanding }?.let {
                        key(it.sent) {
                            ArrivalFab(
                                it.sent,
                                it.stage.shown,
                                it.stage == ArrivalStage.LEAVING,
                                Modifier.matchParentSize(),
                                flown = !desktop,
                                cover = arrivalCover,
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
        covered = viewing?.media?.showing == true,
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
    viewing?.media?.Registers()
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

// The arrival takes the picture out of ClipControl's waiting slot, so none is left on the button after it ends.
@Composable
private fun claimedCover(post: PostState, sent: MediaEvent.Sent, control: ClipControl?): ImageBitmap? {
    var claimed by remember(sent) { mutableStateOf<ImageBitmap?>(null) }
    val waiting = control?.landedCover
    SideEffect {
        // A newer post's picture may land before this composition has seen its arrival.
        val latest = post.ui.flow.post.arrival as? ArrivalPhase.Flying
        if (waiting != null && (latest == null || latest.sent === sent)) {
            claimed = waiting
            control.landedCover = null
        }
    }
    return waiting ?: claimed
}

class PostViewing(val media: MediaViewing, val opened: MediaId, val thumbs: MutableList<String>) {
    fun hostedBy(itemId: String?, row: MediaId): Boolean = media.current.id == itemId || (row == opened && media.current.id !in thumbs)
}

@Composable
private fun rememberPostViewing(post: PostState, ui: PostUiState, share: ShareAction?, owner: PostRingEntry?): PostViewing? {
    val id = ui.viewing ?: return null
    DisposableEffect(post, id) { onDispose { post.viewerGone(id) } }
    val row = ui.posts.firstOrNull { it.media == id } ?: return null
    val inRoom = ui.posts.filter { posted -> posted.media == id || posted.rooms.any { it.id == post.room } }
    inRoom.forEach { key(it.media) { PostMediaFile(post, it) } }
    val items = inRoom.mapNotNull(post::viewerItem).sortedWith(SeriesOrder)
    val start = items.indexOfFirst { it.id == post.viewerItem(row)?.id }
    if (start < 0) return null
    val rowOf = inRoom.associateBy { post.viewerItem(it)?.id }
    val actions = OwnPostActions(
        notified = { rowOf[it.id]?.notified == true },
        notify = { rowOf[it.id]?.let { row -> post.notify(row.media) } },
        delete = { rowOf[it.id]?.let { row -> post.delete(row.media) } },
    )
    val series = TileSeries(items, seen = items.mapTo(HashSet()) { it.id }, own = true, onShare = share, ownActions = actions, owner = owner)
    val viewing = rememberMediaViewing(series, start, DpSize(PostedHeroHeight, PostedHeroHeight), post::closeViewer) ?: return null
    val thumbs = remember(id) { mutableStateListOf<String>() }
    return PostViewing(viewing, id, thumbs)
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
                is MediaEvent.Sent -> Unit
            }
            post.consumed(event)
        }
    }
    if (clips != null) ClipEvents(post, clips)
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

@Composable
private fun rememberSay(post: PostState, button: Answer<ClipAnswer>): suspend (ClipAnswer) -> Unit {
    val runner = LocalRunner.current
    val swipe = LocalRoomSwipe.current
    val page = LocalPageBack.current
    val layers = page.layers
    val pageCovered = !page.enabled
    return remember(post, button, runner, swipe, layers, pageCovered) {
        { answer ->
            val covered = pageCovered || swipe?.fabHidden == true || layers?.any == true
            if (covered || post.ui.flow.post.cutting != null || post.ui.send.pending != null) {
                runner.tell(loadString(answer.text), NoticeKind.ERROR, answer.hold)
            } else {
                button.show(answer)
            }
        }
    }
}
