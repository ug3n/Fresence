package app.fresence.ui.media.capture

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.clipFirstFrame
import app.fresence.card.tile.clipPreview
import app.fresence.model.ClientError
import app.fresence.model.MediaId
import app.fresence.ui.media.PostMediaFile
import app.fresence.ui.media.PostRow
import app.fresence.ui.media.PostState
import app.fresence.ui.media.PostUiState
import app.fresence.ui.media.RoomCamera
import app.fresence.ui.media.rememberPostedFrame
import app.fresence.ui.model.roomLabel
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.Platform
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_full
import app.fresence.ui.resources.photo_source_camera
import app.fresence.ui.resources.send_failed
import app.fresence.ui.room.CameraGlyph
import app.fresence.ui.room.FabGlyph
import app.fresence.ui.room.KeepScreenTurn
import app.fresence.ui.room.ScreenBrightness
import app.fresence.ui.room.ScreenTurn
import app.fresence.ui.room.clip.ClipEditor
import app.fresence.ui.room.clip.ClipFabGlyph
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipMaxLength
import app.fresence.ui.room.clip.ClipTrimPlayer
import app.fresence.ui.room.clip.litScheme
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeAnchor
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Runner
import app.fresence.uikit.Symbol
import app.fresence.uikit.attempt
import app.fresence.uikit.blockTouches
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.snapshot.snapshotFlow
import coil3.compose.AsyncImage
import fresence.local.v1.ViewfinderShape
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val PictureSide = 200.dp
internal const val FULL_BUTTON_ALPHA = 0.38f

// Holds the control so that a clip let go right before the room or the camera closes is still handed over.
class CaptureCameraState(val recorder: ClipRecorder, shapes: Flow<ViewfinderShape> = emptyFlow()) : UiViewModel() {
    var viewfinder by mutableStateOf(ViewfinderShape.VIEWFINDER_SHAPE_UNSPECIFIED)
        private set
    private var held: CaptureControl? = null

    init {
        work.launch { shapes.collect { viewfinder = it } }
    }

    fun control(shots: CaptureShots, haptics: Haptics, post: PostState): CaptureControl =
        held ?: CaptureControl(CaptureState(post.room, camera = recorder.camera), shots, haptics, work, ::deleteShotFile)
            .also { held = it }
}

@Composable
fun BoxScope.CaptureRoom(
    holder: CaptureCameraState?,
    shots: CaptureShots?,
    post: PostState,
    platform: Platform,
    layer: @Composable BoxScope.(RoomCamera?) -> Unit,
) {
    val haptics = rememberHaptics()
    val control = remember(holder, shots) { shots?.let { holder?.control(it, haptics, post) } }
    val camera = remember(control) { control?.let(::CaptureRoomCamera) }
    layer(camera)
    if (holder == null || shots == null || control == null) return
    SideEffect { control.enter(post.room) }
    // The room button holds the recording too, so the limit is watched while no camera is on screen.
    LaunchedEffect(control) { control.watch() }
    LaunchedEffect(post, shots) { post.removed.collect(shots::hide) }
    LaunchedEffect(holder, control) { snapshotFlow { control.state.camera }.collect { holder.recorder.camera = it } }
    CaptureOverlay(holder.recorder, control, shots, post, platform, holder.viewfinder)
}

private class CaptureRoomCamera(private val control: CaptureControl) : RoomCamera {
    override val side get() = control.state.camera

    override fun takePhoto() = control.openFor(CaptureMode.PHOTO)

    override fun recordClip() = control.openFor(CaptureMode.VIDEO)

    @Composable
    override fun Button(menuOpen: Boolean, checked: Boolean, onMenu: () -> Unit) = CaptureButton(control, menuOpen, checked, onMenu)
}

@Composable
private fun CaptureButton(control: CaptureControl, menuOpen: Boolean, checked: Boolean, onMenu: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(Res.string.photo_source_camera)
    val full = stringResource(Res.string.capture_full).takeIf { control.state.blocked == CaptureBlock.FULL && !menuOpen }
    val tap = {
        if (menuOpen) {
            onMenu()
        } else {
            control.press()
            control.release()
        }
    }
    val touch = if (menuOpen) Modifier.blockTouches(onPress = onMenu) else Modifier.captureTouch(control)
    Surface(
        shape = CircleShape,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        modifier = Modifier
            .heightIn(min = ClipFabSize)
            .widthIn(min = ClipFabSize)
            .alpha(
                when {
                    control.state.open -> 0f
                    full != null -> FULL_BUTTON_ALPHA
                    else -> 1f
                },
            )
            .semantics {
                contentDescription = description
                full?.let { stateDescription = it }
                role = Role.Button
                onClick {
                    tap()
                    true
                }
            }
            .then(touch),
    ) {
        FabGlyph(checked, { colors.onPrimaryContainer }) {
            CameraGlyph(control.state.camera, { colors.onPrimaryContainer }, size = ClipFabGlyph, cross = menuOpen)
        }
    }
}

@Composable
private fun BoxScope.CaptureOverlay(
    recorder: ClipRecorder,
    control: CaptureControl,
    shots: CaptureShots,
    post: PostState,
    platform: Platform,
    viewfinder: ViewfinderShape,
) {
    val stage = control.state.stage
    BackHandler(enabled = stage != CaptureStage.Closed, onBack = control::back)
    // A hold on the room button has no camera on screen yet to run its clock.
    if (stage is CaptureStage.Pressed && stage.fromRoom) LaunchedEffect(control) { control.follow() }
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = control.state.open
    openAmount(shown)
    if (!shown.currentState && !shown.targetState) return
    val runner = LocalRunner.current
    var asked by remember { mutableStateOf(recorder.permitted) }
    LaunchedEffect(control) {
        runner.askCapture(recorder, control)
        asked = true
    }
    if (!asked) return
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (recorder.permitted) control.deny(false) }
    // A closing camera lets the touches through, so the room button can open it again.
    val touches = if (control.state.open) Modifier.blockTouches() else Modifier
    CaptureScreen(recorder, control, shots, post, platform, viewfinder, Modifier.fillMaxSize().then(touches))
}

private suspend fun Runner.askCapture(recorder: ClipRecorder, control: CaptureControl) {
    val allowed = recorder.permitted || attempt { recorder.requestPermissions() }.getOrDefault(false)
    control.deny(!allowed)
    if (!allowed) recorder.refusal?.let { tell(loadString(it.text), NoticeKind.ERROR, it.hold) }
}

@Composable
private fun CaptureScreen(
    recorder: ClipRecorder,
    control: CaptureControl,
    shots: CaptureShots,
    post: PostState,
    platform: Platform,
    viewfinder: ViewfinderShape,
    modifier: Modifier = Modifier,
) {
    val session = recorder.rememberSession()
    val taken by shots.uiState.collectAsStateWithLifecycle()
    val posted by post.uiState.collectAsStateWithLifecycle()
    val state = control.state
    KeepScreenTurn(if (state.recording) ScreenTurn.HELD else ScreenTurn.FREE)
    val lit = session.torch == true && state.camera == ClipCamera.FRONT && state.stage != CaptureStage.Looking
    ScreenBrightness(lit)
    if (state.stage == CaptureStage.Looking) {
        val chosen = taken.items.firstOrNull { it.id == control.chosen } ?: taken.items.firstOrNull()
        posted.rowOf(chosen?.media)?.let { row -> key(row.media) { PostMediaFile(post, row) } }
    }
    taken.editing?.let { editing -> TellRefusal(taken.shots.firstOrNull { it.key == editing.key }?.refusal) }
    val outside = rememberOutside(recorder, control, shots, post, platform, rememberMediaShare(platform.mediaShare))
    val name = posted.targets.firstOrNull { it.id == post.room }?.name.orEmpty()
    val bright = remember { litScheme() }
    val clips = remember { mutableStateMapOf<Any, ClipEditor>() }
    MaterialTheme(colorScheme = if (lit) bright else MaterialTheme.colorScheme) {
        BoxWithConstraints(modifier) {
            val insets = WindowInsets.safeDrawingWithoutKeyboard.asPaddingValues()
            val screen = DpSize(maxWidth, maxHeight)
            val top = insets.calculateTopPadding()
            val bottom = insets.calculateBottomPadding()
            val zoom = control.zoomRange
            val lenses = control.lenses
            val geometry = remember(screen, top, bottom, zoom, lenses) { CaptureGeometry(screen, top, bottom, zoom, lenses.size) }
            // No picture here is drawn wider than the card, the open one included.
            val openSide = with(LocalDensity.current) { geometry.card.width.roundToPx() }
            CaptureCamera(
                control,
                session,
                taken,
                geometry,
                lenses,
                posted.targets,
                roomLabel(name),
                outside,
                picture = { item, placed -> ShotPicture(item, post, this, openSide, placed) },
                viewfinder = viewfinder,
                player = { item, watched, placed -> WatchedClip(item, watched, post, clips, placed) },
                clips = clips,
            )
            // Notices go above the buttons, not above the room's button hidden behind the camera.
            if (state.open) NoticeAnchor(Modifier.at(geometry.controls)) { Box(Modifier.fillMaxSize()) }
        }
    }
}

@Composable
private fun TellRefusal(refusal: ClientError?) {
    val runner = LocalRunner.current
    LaunchedEffect(refusal) { if (refusal != null) runner.tell(loadString(Res.string.send_failed), NoticeKind.ERROR) }
}

@Composable
private fun rememberOutside(
    recorder: ClipRecorder,
    control: CaptureControl,
    shots: CaptureShots,
    post: PostState,
    platform: Platform,
    share: ShareAction?,
): CaptureActions {
    val runner = LocalRunner.current
    return remember(recorder, control, shots, post, platform, share) {
        CaptureActions(
            edit = platform.clipMaker?.let { maker -> { key -> shots.edit(key, maker) } },
            gallery = {
                control.back()
                val maker = platform.clipMaker
                val picker = platform.mediaPicker.takeIf { maker != null }
                if (picker != null) {
                    runner.run("pick_media", { post.pickMedia(picker, maker) })
                } else {
                    post.photoSources.firstOrNull { it != PhotoSource.CAMERA }?.let { post.pick(it) }
                }
            },
            allow = { runner.run("capture_allow", { runner.askCapture(recorder, control) }) },
            send = shots::sendEdit,
            drop = shots::deleteEdit,
            share = { item ->
                val row = post.ui.rowOf(item.media)
                val shot = (item as? StripItem.Shot)?.shot
                if (row != null) {
                    post.viewerItem(row)?.let { share?.invoke(it) }
                } else if (shot?.file != null) {
                    share?.file?.invoke(shot.file, if (shot.kind == Kind.KIND_PHOTO) "image/jpeg" else "video/mp4")
                }
            },
            toggleRoom = { item, room -> item.media?.let { post.togglePosted(it, room) } },
            delete = { item -> item.media?.let(post::delete) },
            decoding = { item, side -> post.decodeFor(item.media, side) },
        )
    }
}

private fun PostUiState.rowOf(media: MediaId?): PostRow? = posts.firstOrNull { it.media == media }

private fun PostState.decodeFor(media: MediaId?, side: Int): (suspend () -> Unit)? {
    val ref = ui.rowOf(media)?.ref?.takeIf { awaitsDecode(it, side) } ?: return null
    return { thumbnail(ref, side) }
}

@Composable
private fun ShotPicture(item: StripItem, post: PostState, whole: WholeShot?, openSide: Int, modifier: Modifier = Modifier) {
    val posted by post.uiState.collectAsStateWithLifecycle()
    val shot = (item as? StripItem.Shot)?.shot
    val cover = item.cover
    val lastKnownRow = remember(item.id) { Ref<PostRow>() }
    posted.rowOf(item.media)?.let { lastKnownRow.value = it }
    val row = lastKnownRow.value
    val file = shot?.file
    var cellSide by remember { mutableIntStateOf(0) }
    // A flying picture grows to the open one, so it is decoded for where it lands. Not read in a
    // subcomposition: WholeShot learns the size of its picture in the composition that shows its face.
    val side = if (whole != null) openSide else cellSide
    val measured = modifier.onSizeChanged { cellSide = maxOf(it.width, it.height) }
    Box(measured.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        val fill = Modifier.fillMaxSize()
        val placeholder = cover ?: row?.clip?.let { clipPreview(it.thumbhash) }
        if (placeholder != null) {
            Image(placeholder, null, fill, contentScale = ContentScale.Crop)
        } else if (row == null && file == null) {
            Symbol("photo_camera", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            file != null && shot.kind == Kind.KIND_PHOTO -> PhotoFile(whole, file, fill)
            file != null -> ClipPicture(whole, file, fill)
        }
        if (row != null) PostPicture(post, row, side, whole, fill)
    }
}

@Composable
private fun WatchedClip(item: StripItem, watched: Boolean, post: PostState, clips: SnapshotStateMap<Any, ClipEditor>, modifier: Modifier = Modifier) {
    if (item.kind == Kind.KIND_PHOTO) return
    val playing = remember(item.id) { Ref<String>() }
    val file = playing.value ?: (item as? StripItem.Shot)?.shot?.file ?: item.media?.let { post.files.file(it.bytes.hex()) } ?: return
    playing.value = file
    WatchedFile(item.id, file, watched, clips, modifier)
}

@Composable
internal fun WatchedFile(key: Any, file: String, watched: Boolean, clips: SnapshotStateMap<Any, ClipEditor>, modifier: Modifier = Modifier) {
    val editor = remember(file) { ClipEditor(ClipTake(file, ClipMaxLength)) }
    DisposableEffect(clips, key, editor) {
        clips[key] = editor
        onDispose { if (clips[key] === editor) clips.remove(key) }
    }
    LaunchedEffect(editor, watched) { if (watched == (editor.paused != null)) editor.togglePause() }
    ClipTrimPlayer(editor, modifier, enabled = watched)
}

@Composable
private fun PostPicture(post: PostState, row: PostRow, side: Int, whole: WholeShot?, modifier: Modifier = Modifier) {
    val bitmap by produceState(post.cachedThumbnail(row.ref, side), row.ref, side) { if (side > 0) value = post.thumbnail(row.ref, side) ?: value }
    val shown = row.clip?.let { rememberPostedFrame(post, row.media, it, PictureSide) } ?: bitmap
    shown?.let { BitmapPicture(whole, it, modifier) }
}

@Composable
private fun ClipPicture(whole: WholeShot?, file: String, modifier: Modifier = Modifier) {
    val decoder = cardAmbient().decoder
    val frame by produceState<ImageBitmap?>(null, file) { value = clipFirstFrame(file, decoder = decoder) }
    frame?.let { BitmapPicture(whole, it, modifier) }
}

@Composable
private fun BitmapPicture(whole: WholeShot?, bitmap: ImageBitmap, modifier: Modifier = Modifier) {
    val source = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    WholePicture(whole, source, modifier) { placed, scale -> Image(bitmap, null, placed, contentScale = scale) }
}

@Composable
private fun PhotoFile(whole: WholeShot?, file: String, modifier: Modifier = Modifier) {
    var source by remember(file) { mutableStateOf(Size.Unspecified) }
    WholePicture(whole, source, modifier) { placed, scale ->
        AsyncImage(file, null, placed, contentScale = scale, onSuccess = { source = it.painter.intrinsicSize })
    }
}
