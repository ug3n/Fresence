package app.fresence.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.Picture
import app.fresence.media.ClipVideo
import app.fresence.model.MediaKind
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_send_title
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.room.SendBar
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipFrameCorner
import app.fresence.ui.room.clip.OVERLAY_ALPHA
import app.fresence.ui.room.clip.PictureInset
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LayerBack
import app.fresence.uikit.LayerBackHandler
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.MotionProgress
import app.fresence.uikit.NoticeSlot
import app.fresence.uikit.TextButton
import app.fresence.uikit.blockTouches
import app.fresence.uikit.clearOf
import app.fresence.uikit.rememberNoticeSlot
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.resources.action_cancel
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleEnd
import coil3.compose.AsyncImage
import fresence.media.v1.Kind
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private const val PREVIEW_ASPECT = 4f / 4.4f
private val PreviewMaxHeight = 360.dp
private val SendPreviewHeight = 380.dp
private val SendDialogWidth = 760.dp
private val DialogActionHeight = 48.dp
private val PreviewCorner = ClipFrameCorner
private val ControlsRise = 32.dp
private const val PREVIEW_ENTER_SCALE = 0.92f
private const val SEND_REST = 0.001f
const val SEND_DISMISS_TAG = "send-dismiss"
private const val SHOWN = 1f
private const val FLOWN = 2f
private const val CHROME_GONE_AT = 0.4f
private const val SEND_LABEL_GONE_AT = 0.3f
private const val SEND_TINT_DONE_AT = 0.5f
const val SEND_PREVIEW_TAG = "send_preview"

@Composable
fun BoxScope.SendStep(
    post: PostState,
    ui: PostUiState,
    fab: Rect?,
    controlsBottom: Dp,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit = post::dismissPending,
    onClose: () -> Unit = {},
) {
    val closing = ui.send is SendPhase.Closing
    val dismissed = ui.send is SendPhase.Dismissed
    val pending = ui.send.drawn
    val kind = pending?.kind ?: ui.preparing ?: return
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val send = rememberSettle(0f, Motion.panel(SEND_REST))
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(closing) {
        val end = send.settleTo(if (closing) FLOWN else SHOWN)
        if (closing && end == SettleEnd.Rest) close()
    }
    val dismissTranslation = remember { LayerBack() }
    var travel by remember { mutableIntStateOf(0) }
    val progress = remember(send, dismissTranslation) {
        object : MotionProgress {
            override val value get() = send.value - dismissTranslation.value / travel.coerceAtLeast(1)
            override val target get() = if (dismissTranslation.closing) 0f else send.target
        }
    }
    MarkFrames(FrameAction.SEND_FLIGHT, progress) { send.running || dismissTranslation.active || dismissTranslation.moving }
    LaunchedEffect(dismissed, travel) {
        if (dismissed && travel > 0) dismissTranslation.close(travel.toFloat())
    }
    LayerBackHandler(
        dismissTranslation,
        open = !closing && !dismissed,
        travel = { travel.toFloat() },
        action = FrameAction.SEND_FLIGHT,
        canClose = { !ui.submitting },
        onCommit = { _, _ -> onDismiss() },
        closed = { close() },
    )
    var controlsHeight by remember { mutableIntStateOf(0) }
    val notice = rememberNoticeSlot()
    val appear = { send.value.coerceIn(0f, SHOWN) }
    val fade = { 1f - ((send.value - SHOWN) / CHROME_GONE_AT).coerceIn(0f, 1f) }
    val flight = { (send.value - SHOWN).coerceIn(0f, 1f) }
    Box(
        modifier
            .matchParentSize()
            .onSizeChanged { travel = it.height }
            .graphicsLayer { alpha = fade() * appear() * (1f - dismissTranslation.value / travel.coerceAtLeast(1)).coerceIn(0f, 1f) }
            .background(colors.surface.copy(alpha = OVERLAY_ALPHA))
            .blockTouches(!closing && !dismissed),
    )
    Box(Modifier.matchParentSize().graphicsLayer { translationY = dismissTranslation.value }.testTag(SEND_DISMISS_TAG)) {
        val rising = Modifier.graphicsLayer {
            alpha = appear() * fade()
            translationY = (1f - appear()) * ControlsRise.toPx()
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 24.dp, end = 24.dp, bottom = controlsBottom)
                .onSizeChanged { controlsHeight = it.height },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RoomToggles(ui.targets, ui.chosen, post::toggle, rising, enabled = !closing && !dismissed)
            val sendFade = if (fab != null) ({ 1f }) else fade
            val sendRising = Modifier.graphicsLayer {
                alpha = appear() * sendFade()
                translationY = (1f - appear()) * ControlsRise.toPx()
            }
            val sendModifier = fab?.let { Modifier.flownTo(it, flight).then(sendRising) } ?: sendRising
            SendRow(
                post,
                ui,
                enabled = !closing && !dismissed,
                sendModifier = sendModifier,
                restModifier = rising,
                held = closing,
                contentFade = { 1f - (flight() / SEND_LABEL_GONE_AT).coerceIn(0f, 1f) },
            )
        }
        val isClip = kind == Kind.KIND_CLIP
        val target = fab?.let { with(density) { Rect(it.center, ClipFabSize.toPx() / 2 - PictureInset.toPx()) } }
        val above = with(density) { controlsHeight.toDp() } + controlsBottom + 24.dp
        NoticeSlot(Modifier.align(Alignment.TopCenter).statusBarsPadding(), notice)
        Box(
            Modifier.matchParentSize().statusBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = above).clearOf(notice, 56.dp),
            contentAlignment = Alignment.Center,
        ) {
            SendPreview(
                pending,
                kind,
                flight,
                target,
                Modifier
                    .heightIn(max = PreviewMaxHeight)
                    .aspectRatio(if (isClip) 1f else PREVIEW_ASPECT, matchHeightConstraintsFirst = true)
                    .graphicsLayer {
                        alpha = appear()
                        val scale = PREVIEW_ENTER_SCALE + (1f - PREVIEW_ENTER_SCALE) * appear()
                        scaleX = scale
                        scaleY = scale
                    },
            )
        }
    }
}

@Composable
private fun SendPreview(pending: PendingMedia?, kind: MediaKind, flight: () -> Float, target: Rect?, modifier: Modifier = Modifier) {
    val clip = kind == Kind.KIND_CLIP
    val corner = with(LocalDensity.current) { PreviewCorner.toPx() }
    var home by remember { mutableStateOf<Rect?>(null) }
    Box(
        modifier
            .onGloballyPositioned { home = it.boundsInRoot() }
            .graphicsLayer {
                val from = home
                val t = flight()
                if (from != null && target != null && t > 0f) {
                    val scale = 1f + (target.width / minOf(size.width, size.height) - 1f) * t
                    scaleX = scale
                    scaleY = scale
                    translationX = (target.center.x - from.center.x) * t
                    translationY = (target.center.y - from.center.y) * t
                }
                shape = FlightShape(t.coerceIn(0f, 1f), corner)
                this.clip = true
            }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (pending == null) return@Box
        if (clip) {
            ClipVideo(pending.file.path, sound = false, limit = null, onEnded = {}, modifier = Modifier.fillMaxSize().testTag(SEND_PREVIEW_TAG))
        } else {
            Picture(pending.file.path, onError = {}, Modifier.squaredBy(flight).testTag(SEND_PREVIEW_TAG), fadeAfterBlank = true)
        }
    }
}

// The clip button shows the photo cropped to a square; the flight ends on that crop so the handoff shows no jump.
private fun Modifier.squaredBy(flight: () -> Float): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val t = flight().coerceIn(0f, 1f)
    val side = minOf(width, height)
    val placeable = measurable.measure(Constraints.fixed(lerp(width, side, t), lerp(height, side, t)))
    layout(width, height) { placeable.place((width - placeable.width) / 2, (height - placeable.height) / 2) }
}

internal class PillAt(private val width: Float, private val height: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val left = (size.width - width) / 2
        val top = (size.height - height) / 2
        return Outline.Rounded(RoundRect(left, top, left + width, top + height, CornerRadius(minOf(width, height) / 2)))
    }
}

private class FlightShape(private val t: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val side = minOf(size.width, size.height)
        val width = size.width + (side - size.width) * t
        val height = size.height + (side - size.height) * t
        val left = (size.width - width) / 2
        val top = (size.height - height) / 2
        val radius = corner + (side / 2 - corner) * t
        return Outline.Rounded(RoundRect(left, top, left + width, top + height, CornerRadius(radius)))
    }
}

@Composable
private fun Modifier.flownTo(fab: Rect, flight: () -> Float): Modifier {
    val colors = MaterialTheme.colorScheme
    var placed by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onPlaced { placed = it }
        .graphicsLayer {
            val t = flight().coerceIn(0f, 1f)
            val home = placed?.takeIf { it.isAttached }?.boundsInRoot()
            if (home == null || t == 0f) return@graphicsLayer
            translationX = (fab.center.x - home.center.x) * t
            translationY = (fab.center.y - home.center.y) * t
            shape = PillAt(lerp(size.width, fab.width, t), lerp(size.height, fab.height, t))
            clip = true
        }
        .drawWithContent {
            drawContent()
            drawRect(colors.primaryContainer, alpha = (flight() / SEND_TINT_DONE_AT).coerceIn(0f, 1f))
        }
}

@Composable
private fun SendRow(
    post: PostState,
    ui: PostUiState,
    modifier: Modifier = Modifier,
    sendModifier: Modifier = Modifier,
    restModifier: Modifier = Modifier,
    enabled: Boolean = true,
    held: Boolean = false,
    contentFade: () -> Float = { 1f },
) {
    SendBar(
        notify = ui.notify,
        canSend = ui.canPost,
        onSend = post::send,
        onNotify = post::toggleNotify,
        modifier = modifier,
        enabled = enabled,
        sendModifier = sendModifier,
        restModifier = restModifier,
        held = held,
        contentFade = contentFade,
        failure = post.sendFailure,
    )
}

@Composable
fun SendSheet(post: PostState, ui: PostUiState, desktop: Boolean, modifier: Modifier = Modifier, onClose: () -> Unit = {}) {
    val pending = ui.send.drawn ?: return
    val closing = ui.send is SendPhase.Closing || ui.send is SendPhase.Dismissed
    val colors = MaterialTheme.colorScheme
    if (rememberLayoutClass(desktop) == LayoutClass.DESKTOP) {
        FresenceSheet(
            if (closing) onClose else post::dismissPending,
            padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp),
            closing = closing,
            dialog = true,
            dialogWidth = SendDialogWidth,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.height(SendPreviewHeight).aspectRatio(PREVIEW_ASPECT, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainerHigh),
                ) {
                    if (pending.kind == Kind.KIND_CLIP) {
                        ClipVideo(pending.file.path, sound = false, limit = null, onEnded = {}, modifier = Modifier.fillMaxSize())
                    } else {
                        AsyncImage(pending.file.path, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
                Column(Modifier.weight(1f).heightIn(max = SendPreviewHeight), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(Res.string.media_send_title), style = MaterialTheme.typography.headlineSmall)
                        RoomToggles(ui.targets, ui.chosen, post::toggle, enabled = !ui.submitting, stretch = false)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = post::dismissPending, modifier = Modifier.height(DialogActionHeight), shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(KitRes.string.action_cancel))
                        }
                        SendRow(post, ui, Modifier.weight(1f), enabled = !ui.submitting)
                    }
                }
            }
        }
        return
    }
    PostSheet(if (closing) onClose else post::dismissPending, desktop, done = false, closing = closing) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .heightIn(max = PreviewMaxHeight)
                        .aspectRatio(PREVIEW_ASPECT, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(28.dp))
                        .background(colors.surfaceContainerHigh),
                ) {
                    if (pending.kind == Kind.KIND_CLIP) {
                        ClipVideo(pending.file.path, sound = false, limit = null, onEnded = {}, modifier = Modifier.fillMaxSize())
                    } else {
                        AsyncImage(pending.file.path, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
                RoomToggles(ui.targets, ui.chosen, post::toggle, enabled = !ui.submitting)
            }
            SendRow(post, ui, enabled = !ui.submitting)
        }
    }
}
