@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:modifier-missing-check")

package app.fresence.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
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
import app.fresence.card.tile.cardAmbient
import app.fresence.ui.clip.ClipAnswer
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.model.PersonUi
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.clip_sent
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
import app.fresence.ui.room.clip.DirectSend
import app.fresence.ui.room.clip.FabMargin
import app.fresence.ui.room.clip.StepLayer
import app.fresence.ui.room.hiddenWhileHinting
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.ui.rooms.rememberOwnerEntry
import app.fresence.ui.shortReason
import app.fresence.uikit.Answer
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.LocalPageBack
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notice
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.NoticeResult
import app.fresence.uikit.OpenLayers
import app.fresence.uikit.PageBack
import app.fresence.uikit.Runner
import app.fresence.uikit.describe
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingWithoutKeyboard
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import app.fresence.uikit.resources.Res as KitRes

// The phone's camera of a room. The desktop has none and keeps its own recorder and send step.
interface RoomCamera {
    val side: ClipCamera

    fun takePhoto()

    fun recordClip()

    @Composable
    fun Button(menuOpen: Boolean, onMenu: () -> Unit)
}

@Composable
private fun RoomFab(camera: RoomCamera?, clips: ClipRecorderState?, menuOpen: Boolean, busy: Boolean, answer: Answer<ClipAnswer>, onTap: () -> Unit) {
    if (camera != null) {
        camera.Button(menuOpen, onTap)
    } else if (clips != null) {
        ClipFab(clips.recorder, clips.control, menuOpen = menuOpen, onTap = onTap, sending = busy)
    } else {
        PhotoFab(answer, onClick = onTap)
    }
}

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
    camera: RoomCamera? = null,
    posts: PostLine? = null,
    owner: PersonUi? = null,
    connection: ConnectionPanelHost? = null,
) {
    val runner = LocalRunner.current
    val own = rememberOwnLayers()
    val ownerEntry = owner?.let { rememberOwnerEntry(it) }
    fun send(event: PostEvent) = post.on(event)
    DisposableEffect(post) { onDispose(post::closeSend) }
    var fabBounds by remember { mutableStateOf<Rect?>(null) }
    val maker = platform.clipMaker
    val lift = if (camera != null || clips != null) ClipFabLift else 0.dp
    val bottom = WindowInsets.safeDrawingWithoutKeyboard.asPaddingValues().calculateBottomPadding()
    val posted = post.uiState.collectAsStateWithLifecycle()
    val ui by remember(post) { derivedStateOf(SamePending) { posted.value.let { if (it.pending == null) it.copy(chosen = emptySet()) else it } } }
    val phase = ui.flow.post
    val viewing = rememberPostViewing(post, ui, rememberMediaShare(platform.mediaShare), ownerEntry, MenuScale.of(desktop).thumb)
    LaunchedEffect(ui.deleteAfterViewer != null, viewing) { if (ui.deleteAfterViewer != null) viewing?.close() }
    val fabAnswer = clips?.control?.answer ?: remember { Answer<ClipAnswer> { it.hold } }

    fun pickMedia(picker: MediaPicker?) = runner.run("pick_media", { post.pickMedia(picker, maker) })

    fun toggleMenu() {
        send(PostEvent.MenuToggled)
        if (!post.ui.flow.post.menuOpen) posts?.menuClosed(post.ui)
    }

    val request = posts?.head
    LaunchedEffect(request, posts?.newest, post, ui.canCapture, ui.submitting, ui.stepUp, phase.cutting) {
        if (request != null && post.accept(request, maker, own.layers?.anyAround == true, camera) { clips?.start() }) posts.handled(request)
    }
    PostEvents(post, outbox, clips, fabAnswer.takeIf { camera == null })

    val dip = LocalRoomSwipe.current?.fabDip
    val dipRoom = with(LocalDensity.current) { (FabMargin + lift).toPx() }
    if (dip != null) SideEffect { dip.room = dipRoom }
    Box(Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, dip?.value?.roundToInt() ?: 0) }.padding(bottom = bottom + FabMargin + lift)) {
        NoticeAnchor {
            AnimatedVisibility(!hidesFab(LocalRoomSwipe.current, LocalMediaScreen.current), enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                val hinting = LocalRoomSwipe.current?.takeIf { camera != null || clips != null }
                val hidden = (if (hinting != null) Modifier.hiddenWhileHinting(hinting) else Modifier).alpha(if (phase.cutting != null) 0f else 1f)
                if (hinting != null) SideEffect { (camera?.side ?: clips?.control?.camera)?.let { hinting.fabCamera = it } }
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
                    RoomFab(camera, clips, phase.menuOpen, sending.underWay || phase.arriving, fabAnswer) { toggleMenu() }
                    val clipLanding = clips?.control?.gesture?.stage == ClipStage.SENT
                    (phase.arrival as? ArrivalPhase.Flying)?.takeIf { ui.send !is SendPhase.Closing && !clipLanding }?.let {
                        key(it.sent) {
                            ArrivalFab(
                                it.sent,
                                it.stage.shown,
                                it.stage == ArrivalStage.LEAVING,
                                Modifier.matchParentSize(),
                                flown = !desktop && it.sent.flown,
                                cover = it.sent.cover,
                                uploaded = { outbox.ring.takeOver(it.sent.upload, it.uploaded) },
                            )
                        }
                    }
                    val mark = Modifier.matchParentSize()
                    FabOutboxMark(sending.underWay, sending.sendingProgress, sending.held, mark, sending.ringUpload, outbox.ring, sending.ringSend)
                }
            }
        }
    }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalPageBack provides own) {
        MediaMenuShell(
            phase.menuOpen,
            fabTop = { bottom + FabMargin + lift + ClipFabSize - with(density) { (dip?.value ?: 0f).toDp() } },
            onDismiss = { toggleMenu() },
        ) {
            PostMenuContent(
                post,
                outbox,
                viewing = viewing,
                desktop = desktop,
                onSource = { source ->
                    val picker = platform.mediaPicker.takeIf { source != PhotoSource.CAMERA && maker != null }
                    if (picker != null) pickMedia(picker) else post.pick(source, camera = camera)
                },
                onOpenConnection = connection?.let { host ->
                    {
                        send(PostEvent.MenuClosed)
                        host.open = true
                    }
                },
            )
        }
    }
    LastRoomConfirm(post)
    viewing?.Registers()
    clips?.let { state -> ClipOverlay(state.recorder, state.control, post) }
    CompositionLocalProvider(LocalPageBack provides own) { SendLayer(post, ui, desktop, { fabBounds }, controlsBottom = bottom + FabMargin + lift) }
    maker?.let { CutEditor(post, outbox, phase.cutting, it, desktop, onPickAgain = { pickMedia(platform.mediaPicker) }) }
    (phase.arrival as? ArrivalPhase.Flying)?.let { flying ->
        key(flying.sent) {
            PostArrival(flying.sent, { fabBounds }, flying.stage, phase.menuOpen, { send(PostEvent.Staged(it)) }) { send(PostEvent.ArrivalFinished) }
        }
    }
}

// The menu and the send step count as open for the rest of the page, not as something the send step has to cover.
@Composable
private fun rememberOwnLayers(): PageBack {
    val page = LocalPageBack.current
    return page.copy(layers = remember(page.layers) { OpenLayers(within = page.layers) })
}

@Composable
private fun CutEditor(post: PostState, outbox: OutboxState, cutting: VideoFile?, maker: ClipMaker, desktop: Boolean, onPickAgain: () -> Unit) {
    val cut = updateTransition(cutting, label = "cut_editor")
    val leaveSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val alpha = cut.animateFloat(transitionSpec = { if (targetState == null) leaveSpec else snap() }, label = "cut_editor_alpha") {
        if (it == null) 0f else 1f
    }
    val video = cut.targetState ?: cut.currentState ?: return
    val decoder = cardAmbient().decoder
    val direct = DirectSend(post) { cut ->
        post.clipJob(video, cut, maker, decoder)?.let {
            outbox.sendClip(it)
            post.on(PostEvent.VideoClosed)
        }
    }
    val leaving = cutting == null
    val fade = Modifier.graphicsLayer { this.alpha = if (leaving) alpha.value else 1f }
    val pickAgain = { if (!leaving) onPickAgain() }
    ClipFromVideoScreen(direct, maker, video, pickAgain, { post.on(PostEvent.VideoClosed) }, fade, desktop, leaving = leaving)
}

internal fun PostState.ownActions(rows: List<PostRow>): OwnPostActions {
    val rowOf = rows.associateBy { it.media.bytes.hex() }
    return OwnPostActions(
        delete = { rowOf[it.id]?.let { row -> delete(row.media) } },
        rooms = { item, place -> ViewerRooms(this, item.id, place) },
    )
}

@Composable
private fun rememberPostViewing(post: PostState, ui: PostUiState, share: ShareAction?, owner: PostRingEntry?, thumb: Dp): MediaViewing? {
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
    return rememberMediaViewing(series, opened, DpSize(thumb, thumb), post::closeViewer)
}

// A clip recorded in the room has no pending media here: its own screen plays the outcome.
private fun sendOutcome(post: PostState, ui: PostUiState): Haptic? {
    if (ui.send is SendPhase.Closing) return Haptic.SENT
    return Haptic.SEND_FAILED.takeIf { ui.pending != null && post.sendFailure.value != null }
}

// One call site for the open and the closing sheet: a second one would enter anew before it hides.
@Composable
private fun BoxScope.SendLayer(post: PostState, ui: PostUiState, desktop: Boolean, fabBounds: () -> Rect?, controlsBottom: Dp) {
    HapticOnChange(sendOutcome(post, ui))
    val shown = ui.send.shownIn(ui) ?: return
    if (desktop) {
        SendSheet(post, shown, desktop, onClose = post::closeSend)
    } else {
        val dismiss = { shown.pending?.let(post::dismissSend) ?: Unit }
        key(shown.session) {
            StepLayer(shown.overLayers, dismiss) {
                Box(Modifier.fillMaxSize()) {
                    SendStep(
                        post,
                        shown,
                        if (shown.overLayers) SendPlace.OwnLayer else SendPlace.Home(fabBounds()),
                        controlsBottom = controlsBottom,
                        onDismiss = dismiss,
                        onClose = post::closeSend,
                    )
                }
            }
        }
    }
}

@Composable
private fun PostEvents(post: PostState, outbox: OutboxState, clips: ClipRecorderState?, fabAnswer: Answer<ClipAnswer>?) {
    OutboxEvents(post, outbox)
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
    if (clips != null) ClipEvents(post, clips, clips.control.answer.takeIf { fabAnswer != null })
    DisposableEffect(post) {
        post.removals.offerUndo(true)
        onDispose { post.removals.offerUndo(false) }
    }
    posted.removal?.let { removal ->
        val deleted = if (removal.kind == Kind.KIND_CLIP) Res.string.media_deleted_clip else Res.string.media_deleted_photo
        UndoOffer(removal, deleted, post.removals::undo) { post.removals.finish(it) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { post.removals.finish() }
    // A send may finish after the screen stops, where no Undo would be seen, so it must not wait for one.
    LifecycleStartEffect(post) {
        post.quickSends.offerUndo(true)
        onStopOrDispose { post.quickSends.offerUndo(false) }
    }
    posted.quickSend?.let { sent -> UndoOffer(sent, Res.string.clip_sent, post.quickSends::undo) { post.quickSends.finish(it) } }
}

@Composable
private fun OutboxEvents(post: PostState, outbox: OutboxState) {
    val sent by outbox.uiState.collectAsStateWithLifecycle()
    val runner = LocalRunner.current
    val haptics = rememberHaptics()
    val event = sent.events.firstOrNull() ?: return
    LaunchedEffect(post, event) {
        when (event) {
            is OutboxEvent.Posted -> {
                haptics.play(Haptic.CLIP_SENT)
                post.arrived(event.sent)
            }

            is OutboxEvent.Failed -> {
                haptics.play(Haptic.SEND_FAILED)
                runner.offerClipAgain(outbox, event)
            }
        }
        outbox.consumed(event)
    }
}

private suspend fun Runner.offerClipAgain(outbox: OutboxState, failed: OutboxEvent.Failed) {
    offer(describe(failed.error), loadString(KitRes.string.action_retry), NoticeKind.ERROR) { outbox.sendClip(failed.job) }
}

@Composable
private fun <T : Any> UndoOffer(offered: T, message: StringResource, undo: (T) -> Unit, finish: (T) -> Unit) {
    val notices = LocalRunner.current.notices
    val taken by rememberUpdatedState(undo)
    val closed by rememberUpdatedState(finish)
    LaunchedEffect(offered) {
        try {
            val answer = notices.show(Notice(loadString(message), loadString(Res.string.action_undo), window = UNDO_WINDOW))
            if (answer == NoticeResult.ACTION) taken(offered)
        } finally {
            closed(offered)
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
private fun ClipEvents(post: PostState, clips: ClipRecorderState, answer: Answer<ClipAnswer>?) {
    val recorded by clips.uiState.collectAsStateWithLifecycle()
    val say = rememberSay(post, answer)
    recorded.events.firstOrNull()?.let { event ->
        LaunchedEffect(recorded.events) {
            say(if (event == ClipEvent.PermissionDenied) ClipAnswer.DENIED else ClipAnswer.FAILED)
            clips.consumed(event)
        }
    }
}

private fun hidesFab(swipe: RoomSwipe?, screen: MediaScreen?): Boolean = swipe?.fabHidden == true || screen?.unfolded == true

@Composable
private fun rememberSay(post: PostState, button: Answer<ClipAnswer>?): suspend (ClipAnswer) -> Unit {
    val runner = LocalRunner.current
    val swipe = LocalRoomSwipe.current
    val screen = LocalMediaScreen.current
    val page = LocalPageBack.current
    val layers = page.layers
    val pageCovered = !page.enabled
    return remember(post, button, runner, swipe, screen, layers, pageCovered) {
        { answer ->
            val covered = pageCovered || hidesFab(swipe, screen) || layers?.any == true
            if (button == null || covered || post.ui.flow.post.cutting != null || post.ui.send.pending != null) {
                runner.tell(loadString(answer.text), NoticeKind.ERROR, answer.hold)
            } else {
                button.show(answer)
            }
        }
    }
}
