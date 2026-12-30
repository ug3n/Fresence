package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.fresence.card.media.LocalDrawnAlpha
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.unfold.cardMediaFace
import app.fresence.card.tile.ClipGlyph
import app.fresence.card.tile.ClipStill
import app.fresence.card.tile.Picture
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesOrder
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.rememberClipStill
import app.fresence.media.FileFrameBox
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.fresh_clip
import app.fresence.ui.resources.fresh_open
import app.fresence.ui.resources.fresh_photo
import app.fresence.ui.resources.fresh_photo_and_clip
import app.fresence.ui.resources.posts_clip
import app.fresence.ui.resources.posts_clips
import app.fresence.ui.resources.posts_photo
import app.fresence.ui.resources.posts_photo_and_clip
import app.fresence.ui.resources.posts_photos
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fresh
import app.fresence.uikit.theme.pressSpring
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun FreshPill(
    stack: PillStack,
    expands: Boolean,
    onOpen: (post: SeriesItem?) -> Unit,
    modifier: Modifier = Modifier,
    viewing: () -> MediaViewing? = { null },
) {
    val colors = MaterialTheme.colorScheme
    val fresh = stack.fresh
    val (photos, clips) = stack.all.partition { it is SeriesItem.Shot }.let { it.first.size to it.second.size }
    val label = when {
        photos > 0 && clips > 0 -> stringResource(if (fresh) Res.string.fresh_photo_and_clip else Res.string.posts_photo_and_clip)
        fresh -> stringResource(if (clips > 0) Res.string.fresh_clip else Res.string.fresh_photo)
        clips > 1 -> pluralStringResource(Res.plurals.posts_clips, clips, clips)
        photos > 1 -> pluralStringResource(Res.plurals.posts_photos, photos, photos)
        else -> stringResource(if (clips > 0) Res.string.posts_clip else Res.string.posts_photo)
    }
    val surface = animateColorAsState(if (fresh) colors.secondaryContainer else colors.surfaceContainerHighest, Motion.crossfade())
    val content = animateColorAsState(if (fresh) colors.onSecondaryContainer else colors.onSurfaceVariant, Motion.crossfade())
    val ring = animateColorAsState(if (fresh) colors.fresh else colors.surfaceContainerHighest, Motion.crossfade())
    val press = remember { MutableInteractionSource() }
    val openLabel = stringResource(Res.string.fresh_open)
    Box(
        modifier.clickable(interactionSource = press, indication = null, onClickLabel = openLabel) { onOpen(null) },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .pressSpring(press)
                .testTag(FRESH_PILL_TAG)
                .indication(press, FocusLayer(CircleShape))
                .heightIn(min = PillHeight)
                .clip(CircleShape)
                .drawBehind { drawRect(surface.value) }
                .padding(start = PillInset, end = PillEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PillGap),
        ) {
            PillThumbs(stack, { ring.value }, viewing) { item, leaving ->
                Modifier
                    .focusProperties { canFocus = false }
                    .pressable(enabled = !leaving, onClickLabel = openLabel, interactionSource = press, indication = null) { onOpen(item) }
            }
            AnimatedContent(label, transitionSpec = { LabelRoll }, contentAlignment = Alignment.Center, label = "pill_label") {
                BasicText(it, style = LocalTextStyle.current.merge(MaterialTheme.typography.labelMedium), color = { content.value }, maxLines = 1)
            }
            if (expands) Symbol("keyboard_arrow_down", { content.value }, Modifier.testTag(FRESH_ARROW_TAG), size = ArrowSize)
        }
    }
}

@Composable
private fun PillThumbs(stack: PillStack, ring: () -> Color, viewed: () -> MediaViewing?, tap: @Composable (SeriesItem, leaving: Boolean) -> Modifier) {
    val (thumbs, drawn) = rememberThumbs(stack.items)
    ThumbTouchTargets {
        val viewing = viewed()
        Row(Modifier.padding(end = ThumbOverlap)) {
            drawn.forEachIndexed { index, (item, leaving) ->
                key(item.id) {
                    val hosting = viewing?.takeIf { it.current.id == item.id }
                    val leaves = leaving && hosting == null
                    val presence = remember { Animatable(if (thumbs.opening) 1f else 0f) }
                    LaunchedEffect(leaves) {
                        if (!leaves) thumbs.back(item.id)
                        presence.animateTo(if (leaves) 0f else 1f, Motion.panel(Motion.RestFraction))
                        if (leaves) thumbs.left(item.id)
                    }
                    val glyph = animateFloatAsState(if (hosting?.overlayShows == true) 0f else 1f, Motion.handoffFade, label = "pill_glyph")
                    // A flight draws over the whole pill, so the face a tap on the pill opens lies on top of its neighbour.
                    val depth = if (stack.opensNewest) index.toFloat() else -index.toFloat()
                    key(hosting?.generation) {
                        val face = Modifier.zIndex(depth).thumbSlot { presence.value }.then(tap(item, leaving)).cardMediaFace(viewing, item.id)
                        FreshThumb(item, ring, hosting, { glyph.value }, face)
                    }
                }
            }
            viewing?.takeIf { open -> drawn.none { it.first.id == open.current.id } }?.let { UnseenBehindLastFace(it) }
        }
    }
}

// The default 48 dp touch target of a face would take the taps meant for the pill around it.
@Composable
private fun ThumbTouchTargets(content: @Composable () -> Unit) {
    val platform = LocalViewConfiguration.current
    val narrow = remember(platform) {
        object : ViewConfiguration by platform {
            override val minimumTouchTargetSize = DpSize(0.dp, PillHeight)
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides narrow, content = content)
}

@Composable
private fun UnseenBehindLastFace(viewing: MediaViewing) {
    CompositionLocalProvider(LocalDrawnAlpha provides { 0f }) {
        key(viewing.generation) {
            viewing.ThumbPicture(
                viewing.current.id,
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(0, placeable.height) { placeable.place(-(ThumbSize - ThumbOverlap).roundToPx(), 0) }
                    }
                    .graphicsLayer { alpha = 0f }
                    .size(ThumbSize)
                    .padding(ThumbRing)
                    .mediaSlot(viewing.slot, SlotShape.Circle),
            )
        }
    }
}

@Composable
private fun FreshThumb(item: SeriesItem, ring: () -> Color, viewing: MediaViewing?, glyph: () -> Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .testTag(FRESH_THUMB_TAG)
            .size(ThumbSize)
            .drawBehind { drawCircle(ring()) }
            .padding(ThumbRing)
            .mediaSlot(viewing?.slot, SlotShape.Circle)
            .background(colors.surfaceContainerHighest),
    ) {
        val picture = Modifier.matchParentSize()
        val waited = remember { item.file == null }
        var drawn by remember(item.file) { mutableStateOf(false) }
        if (item is SeriesItem.Shot) {
            val blur = remember(item.photo.thumbhash) { clipPreview(item.photo.thumbhash) }
            val undrawn = if (viewing == null) !drawn else blur != null && !viewing.drawn
            if (item.file == null || waited && undrawn) UnfetchedPhoto(blur, picture)
        }
        if (viewing != null) {
            viewing.ThumbPicture(item.id, picture)
        } else if (item is SeriesItem.Reel) {
            // The thumb opens into the full-screen viewer, whose flight starts from this still before its own decode lands.
            val viewerSide = LocalWindowInfo.current.containerSize.let { maxOf(it.width, it.height) }
            val preview = remember(item.clip.thumbhash) { clipPreview(item.clip.thumbhash) }
            val still = item.file?.let { rememberClipStill(item.post, it, viewerSide) } ?: preview
            val file = item.file
            if (file != null) FileFrameBox(file, still, picture) else ClipStill(still, picture)
        } else {
            item.file?.let { Picture(it, onError = {}, picture, onDraw = { drawn = true }) }
        }
        if (item is SeriesItem.Reel) {
            Symbol(
                ClipGlyph.Play.symbol,
                Modifier.align(Alignment.Center).graphicsLayer { alpha = glyph() },
                size = PlaySize,
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun UnfetchedPhoto(blur: ImageBitmap?, modifier: Modifier = Modifier) {
    if (blur != null) {
        ClipStill(blur, modifier)
        return
    }
    val colors = MaterialTheme.colorScheme
    Box(modifier.background(colors.outlineVariant), contentAlignment = Alignment.Center) {
        Symbol(UNFETCHED_PHOTO_SYMBOL, size = UnfetchedSymbolSize, tint = colors.onSurfaceVariant)
    }
}

internal data class PillStack(val items: List<SeriesItem>, val fresh: Boolean, val all: List<SeriesItem>, val opensNewest: Boolean) {
    fun series(inCard: Boolean): List<SeriesItem> = if (inCard) all else items

    fun opened(posts: List<SeriesItem>): SeriesItem = if (opensNewest) all.last() else posts.first()
}

internal fun pillStack(offRow: List<SeriesItem>, seen: Set<String>?, opensNewest: Boolean = false): PillStack {
    val all = offRow.sortedWith(SeriesOrder)
    return PillStack(all.takeLast(MAX_THUMBS), fresh = seen != null && all.any { it.id !in seen }, all, opensNewest)
}

private class Thumbs {
    private var drawn = emptyList<SeriesItem>()
    private val gone = mutableStateListOf<String>()
    var opening = true
        private set

    fun merge(items: List<SeriesItem>): List<Pair<SeriesItem, Boolean>> {
        opening = opening && drawn.isEmpty()
        val ids = items.mapTo(HashSet()) { it.id }
        val merged = items.toMutableList()
        drawn.forEachIndexed { index, old -> if (old.id !in ids && old.id !in gone) merged.add(minOf(index, merged.size), old) }
        drawn = merged
        return merged.map { it to (it.id !in ids) }
    }

    fun left(id: String) {
        gone += id
    }

    fun back(id: String) {
        gone -= id
    }
}

@Composable
private fun rememberThumbs(items: List<SeriesItem>): Pair<Thumbs, List<Pair<SeriesItem, Boolean>>> {
    val thumbs = remember { Thumbs() }
    return thumbs to thumbs.merge(items)
}

private fun Modifier.thumbSlot(presence: () -> Float): Modifier = this
    .layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val width = ((ThumbSize - ThumbOverlap).toPx() * presence()).roundToInt()
        layout(width, placeable.height) { placeable.place(0, 0) }
    }
    .graphicsLayer {
        val shown = presence().coerceIn(0f, 1f)
        scaleX = shown
        scaleY = shown
        alpha = shown
    }

private val LabelRoll = ContentTransform(
    slideInVertically(Motion.panel(IntOffset.VisibilityThreshold)) { it } + fadeIn(Motion.swapInOverlap),
    slideOutVertically(Motion.panel(IntOffset.VisibilityThreshold)) { -it } + fadeOut(Motion.swapOut),
    sizeTransform = SizeTransform(clip = true) { _, _ -> Motion.panel(IntSize.VisibilityThreshold) },
)

internal const val FRESH_PILL_TAG = "fresh_pill"
internal const val FRESH_THUMB_TAG = "fresh_thumb"
internal const val FRESH_ARROW_TAG = "fresh_arrow"
private const val UNFETCHED_PHOTO_SYMBOL = "image"
private const val MAX_THUMBS = 3
private val PillHeight = 28.dp
private val PillInset = 4.dp
private val PillEnd = 6.dp
private val PillGap = 6.dp
internal val ThumbSize = 20.dp
internal val ThumbOverlap = 6.dp
internal val ThumbRing = 1.5.dp
private val ArrowSize = 18.dp
private val PlaySize = 14.dp
private val UnfetchedSymbolSize = 12.dp
