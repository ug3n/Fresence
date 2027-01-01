package app.fresence.ui.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.ThumbPicture
import app.fresence.card.resources.lifetime_kind_clip
import app.fresence.card.resources.lifetime_kind_photo
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.rememberClipFrame
import app.fresence.media.FileFrameBox
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.model.MediaId
import app.fresence.ui.model.roomLabel
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.lifetime_delete_clip
import app.fresence.ui.resources.lifetime_delete_photo
import app.fresence.ui.resources.posts_last_room_clip
import app.fresence.ui.resources.posts_last_room_photo
import app.fresence.ui.resources.posts_last_room_title
import app.fresence.ui.resources.posts_not_sent
import app.fresence.ui.resources.posts_open_full
import app.fresence.ui.resources.posts_row_left
import app.fresence.ui.resources.posts_row_waiting_space
import app.fresence.ui.room.SourceTile
import app.fresence.ui.room.icon
import app.fresence.ui.room.label
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.scroll.horizontalWheel
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.shortSpanText
import fresence.media.v1.Kind
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.card.resources.Res as CardRes

internal val PostThumbSide = 72.dp
private val MenuInset = 12.dp
private val MenuGap = 8.dp
private const val DISABLED_ALPHA = 0.38f
const val POST_STRIP_TAG = "post_strip"
const val POST_THUMB_TAG = "post_thumb"

internal enum class MenuScale(val thumb: Dp, corner: Dp, val tile: Dp, private val minWidth: Dp) {
    REGULAR(PostThumbSide, 12.dp, 88.dp, 420.dp),
    LARGE(96.dp, 16.dp, 112.dp, 520.dp),
    ;

    val slot = SlotShape.rounded(corner)

    fun width(thumbs: Int): Dp = (MenuInset * 2 + thumb * thumbs + MenuGap * (thumbs - 1).coerceAtLeast(0)).coerceAtLeast(minWidth)

    companion object {
        fun of(desktop: Boolean) = if (desktop) LARGE else REGULAR
    }
}

@Composable
fun PostMenuContent(
    post: PostState,
    outbox: OutboxState,
    modifier: Modifier = Modifier,
    viewing: MediaViewing? = null,
    onSource: (PhotoSource) -> Unit = post::pick,
    onOpenConnection: (() -> Unit)? = null,
    desktop: Boolean = false,
) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    val sending by outbox.uiState.collectAsStateWithLifecycle()
    val failed = sending.failed
    val scale = MenuScale.of(desktop)
    val width = animateDpAsState(scale.width(ui.posts.size + failed.size), Motion.panel(Dp.VisibilityThreshold))
    Column(modifier.widthOf(width).padding(vertical = MenuInset)) {
        AnimatedVisibility(
            ui.posts.isNotEmpty() || failed.isNotEmpty(),
            enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
            exit = shrinkVertically(Motion.panel(IntSize.VisibilityThreshold)) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        ) { PostStrip(post, ui.posts, failed, viewing, onOpenConnection, scale) }
        Row(Modifier.fillMaxWidth().padding(horizontal = MenuInset).height(scale.tile), horizontalArrangement = Arrangement.spacedBy(MenuGap)) {
            post.photoSources.forEach { source ->
                val tile = Modifier.weight(1f).fillMaxHeight().alpha(if (ui.canCapture) 1f else DISABLED_ALPHA)
                SourceTile(source.icon, stringResource(source.label), tile, large = scale == MenuScale.LARGE) {
                    if (ui.canCapture) onSource(source)
                }
            }
        }
    }
}

private fun Modifier.widthOf(width: State<Dp>): Modifier = layout { measurable, constraints ->
    val px = constraints.constrainWidth(width.value.roundToPx())
    val placeable = measurable.measure(constraints.copy(minWidth = px, maxWidth = px))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

@Composable
private fun PostStrip(
    post: PostState,
    posts: List<PostRow>,
    failed: List<OutboxRow>,
    viewing: MediaViewing?,
    onOpenConnection: (() -> Unit)?,
    scale: MenuScale,
) {
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fadeOut = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val placed: LazyItemScope.() -> Modifier = {
        Modifier.animateItem(fadeInSpec = fade, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = fadeOut).size(scale.thumb)
    }
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = if (failed.isEmpty()) posts.lastIndex.coerceAtLeast(0) else 0)
    viewing?.let { FollowPagedThumb(strip, failed.size, posts, it.current.id) }
    LazyRow(
        Modifier.padding(bottom = MenuGap).fillMaxWidth().height(scale.thumb).horizontalWheel(strip).testTag(POST_STRIP_TAG),
        state = strip,
        contentPadding = PaddingValues(horizontal = MenuInset),
        horizontalArrangement = Arrangement.spacedBy(MenuGap),
    ) {
        items(failed, key = { "failed-${it.id}" }) { NotSentThumb(it.kind, scale.slot, onOpenConnection, placed()) }
        items(posts, key = { it.media.bytes.hex() }) { row -> PostThumb(post, row, viewing, scale, onClick = { post.view(row.media) }, placed()) }
    }
}

// The thumb the viewer opened from stays put until it pages: a partly visible one would move under the flight.
@Composable
private fun FollowPagedThumb(strip: LazyListState, before: Int, posts: List<PostRow>, shown: String) {
    val latestPosts by rememberUpdatedState(posts)
    val latestBefore by rememberUpdatedState(before)
    val latestShown by rememberUpdatedState(shown)
    LaunchedEffect(strip) {
        snapshotFlow { latestShown }.drop(1).collect { id ->
            val post = latestPosts.indexOfFirst { it.media.bytes.hex() == id }
            if (post >= 0 && !strip.showsFully(latestBefore + post)) strip.requestScrollToItem(latestBefore + post)
        }
    }
}

private fun LazyListState.showsFully(index: Int): Boolean {
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
    return item.offset >= 0 && item.offset + item.size <= layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
}

@Composable
private fun NotSentThumb(kind: Kind, slot: SlotShape, onOpenConnection: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val description = pluralStringResource(Res.plurals.posts_not_sent, 1, 1)
    val opens = if (onOpenConnection != null) Modifier.pressable(role = null, hover = false) { onOpenConnection() } else Modifier
    Box(
        modifier.clip(slot).background(colors.errorContainer).then(opens).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Symbol(kind.symbol, tint = colors.onErrorContainer)
        Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp), shape = CircleShape, color = colors.error, contentColor = colors.onError) {
            Symbol("priority_high", Modifier.padding(2.dp), size = 14.dp)
        }
    }
}

@Composable
private fun thumbDescription(row: PostRow): String {
    val now by LocalNow.current
    val kind = stringResource(row.kind.label)
    return if (row.awaitsSpace) {
        stringResource(Res.string.posts_row_waiting_space, kind)
    } else {
        stringResource(Res.string.posts_row_left, kind, shortSpanText(row.expiresAt - now))
    }
}

@Composable
private fun PostThumb(post: PostState, row: PostRow, viewing: MediaViewing?, scale: MenuScale, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var failed by remember(row.ref) { mutableStateOf(false) }
    val side = with(LocalDensity.current) { scale.thumb.roundToPx() }
    val bitmap by produceState(post.cachedThumbnail(row.ref, side), row.ref, side) {
        value = post.thumbnail(row.ref, side)
        failed = value == null
    }
    val colors = MaterialTheme.colorScheme
    val description = thumbDescription(row)
    val clip = row.clip
    val still = clip?.let { rememberPostedStill(post, row.media, it, scale.thumb) }
    val place = row.media.bytes.hex()
    val hosting = viewing?.takeIf { it.current.id == place }
    val picture = hosting?.drawn != true
    Box(
        modifier
            .testTag(POST_THUMB_TAG)
            .mediaSlot(hosting?.slot, scale.slot)
            .then(if (picture) Modifier.background(colors.surfaceContainer) else Modifier)
            .semantics { contentDescription = description }
            .pressable(onClickLabel = stringResource(Res.string.posts_open_full), role = null, hover = false) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        val blur = remember(row.photoThumbhash) { clipPreview(row.photoThumbhash) }
        val shown = if (clip != null) still else bitmap ?: blur
        if (shown != null && picture) {
            ThumbStill(post, row, shown)
        } else if (shown == null && picture && (failed || row.kind == Kind.KIND_CLIP)) {
            Symbol(row.kind.symbol, tint = colors.onSurfaceVariant)
        }
        hosting?.ThumbPicture(place, Modifier.matchParentSize())
    }
}

@Composable
private fun ThumbStill(post: PostState, row: PostRow, still: ImageBitmap) {
    val file = row.clip?.let { post.files.file(row.media.bytes.hex()) }
    val fill = Modifier.fillMaxSize()
    if (file != null) FileFrameBox(file, still, fill) else Image(still, null, fill, contentScale = ContentScale.Crop)
}

@Composable
private fun rememberPostedStill(post: PostState, media: MediaId, clip: ClipPost, side: Dp): ImageBitmap? =
    rememberPostedFrame(post, media, clip, side) ?: clipPreview(clip.thumbhash)

@Composable
internal fun rememberPostedFrame(post: PostState, media: MediaId, clip: ClipPost, side: Dp): ImageBitmap? {
    val asker = remember { Any() }
    DisposableEffect(post, media) {
        // Not the viewer's key for this post: whichever left first would drop the other's request.
        val key = "post-thumb-${asker.hashCode()}"
        post.files.show(key, setOf(media))
        onDispose { post.files.hide(key) }
    }
    val px = with(LocalDensity.current) { side.roundToPx() }
    return rememberClipFrame(clip, post.files.file(media.bytes.hex()), px)
}

private val Kind.label: StringResource
    get() = if (this == Kind.KIND_CLIP) CardRes.string.lifetime_kind_clip else CardRes.string.lifetime_kind_photo

private val Kind.symbol: String get() = if (this == Kind.KIND_CLIP) "videocam" else "photo_camera"

@Composable
fun LastRoomConfirm(post: PostState) {
    val ui by post.uiState.collectAsStateWithLifecycle()
    ui.lastRoom?.let { request ->
        val kind = ui.posts.firstOrNull { it.media == request.media }?.kind
        val delete = stringResource(if (kind == Kind.KIND_CLIP) Res.string.lifetime_delete_clip else Res.string.lifetime_delete_photo)
        val room = roomLabel(request.room.name)
        ConfirmDialog(
            title = stringResource(Res.string.posts_last_room_title, room),
            body = stringResource(if (kind == Kind.KIND_CLIP) Res.string.posts_last_room_clip else Res.string.posts_last_room_photo, room),
            confirm = delete,
            onConfirm = { post.confirmLastRoom(request) },
            onDismiss = post::dismissLastRoom,
        )
    }
}

@Composable
internal fun PostSheet(onDismiss: () -> Unit, desktop: Boolean, done: Boolean = true, closing: Boolean = false, content: @Composable () -> Unit) {
    if (desktop) {
        if (closing) {
            LaunchedEffect(onDismiss) { onDismiss() }
            return
        }
        FresenceDialog(
            onDismissRequest = onDismiss,
            text = content,
            confirmButton = {
                if (done) {
                    TextButton(onClick = onDismiss, modifier = Modifier.focusRequester(rememberFocusOnShow()), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(Res.string.action_done))
                    }
                }
            },
        )
    } else {
        FresenceSheet(onDismiss = onDismiss, padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), closing = closing) { content() }
    }
}
