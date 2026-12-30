@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.Art
import app.fresence.card.media.FetchMark
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.OriginMedia
import app.fresence.card.media.Placeholder
import app.fresence.card.media.SeriesOrigin
import app.fresence.card.media.StageGlyphTint
import app.fresence.card.media.aspect
import app.fresence.card.media.onPage
import app.fresence.card.media.viewedItem
import app.fresence.card.resources.Res
import app.fresence.card.resources.lifetime_kind_photo
import app.fresence.card.resources.tile_no_photo
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toInstant
import app.fresence.uikit.Symbol
import app.fresence.uikit.handCursor
import fresence.content.v1.TileShape
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

private val FetchGlyphSize = 32.dp

fun WidgetView.newestPost(): ResolvedElement? = (state as? WidgetState.Shown)?.elements?.values?.firstOrNull()

val ResolvedElement.postId: String get() = element.id.substringAfter(':')

val ResolvedElement.expiresAt: Instant?
    get() = (element.photo?.expires_at ?: element.clip?.expires_at)?.toInstant()

val ResolvedElement.postedAt: Instant?
    get() = (element.photo?.posted_at ?: element.clip?.posted_at)?.toInstant()

internal fun ResolvedElement.lifetime(): Lifetime? = expiresAt?.let { Lifetime(postedAt, it) }

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.PhotoTile(view: WidgetView, photoFile: String?) {
    val post = view.newestPost()
    val photo = post?.element?.photo
    if (post == null || photo == null) {
        Placeholder("photo_camera", stringResource(Res.string.tile_no_photo), Modifier.padding(inset()))
        return
    }
    val waited = remember(post.postId) { photoFile == null }
    val blur = if (waited) remember(photo.thumbhash) { clipPreview(photo.thumbhash) } else null
    if (photoFile == null) {
        Box(Modifier.fillMaxSize()) {
            if (blur == null) {
                Symbol("image", Modifier.align(Alignment.Center), size = FetchGlyphSize, tint = MaterialTheme.colorScheme.outline)
            } else {
                Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            FetchMark(unavailable = { it.photoUnavailable }, tint = if (blur == null) MaterialTheme.colorScheme.onSurfaceVariant else StageGlyphTint)
        }
        return
    }
    val opened = LocalTileOpening.current?.takeIf { it.opened }
    val viewed = opened?.viewer?.viewedItem(post.postId)
    if (viewed != null) return SeriesOrigin(opened.viewer, opened, viewed)
    if (opened == null || photo.width <= 0 || photo.height <= 0) {
        Art(photoFile, "photo_camera", Modifier.fillMaxSize().opensTile(stringResource(Res.string.lifetime_kind_photo)), under = blur)
        return
    }
    val aspect = photo.width.toFloat() / photo.height
    val viewer = opened.viewer
    Box(Modifier.fillMaxSize().onPage(viewer?.pager, opened, post.postId) { viewer?.fullscreen == true }) {
        OriginMedia(post.postId, aspect, picture = photoFile) {
            Art(photoFile, "photo_camera", Modifier.fillMaxSize(), fadeAfterBlank = waited, under = blur)
        }
    }
}

class TileOpening(
    val openedSize: DpSize?,
    val series: SeriesPlayback? = null,
    val segments: List<Segment> = emptyList(),
    items: List<SeriesItem> = emptyList(),
    val viewer: MediaViewerState? = null,
    val closedShape: TileShape = TileShape.TILE_SHAPE_ROUNDED,
    val farewell: SeriesPlayback? = null,
    val landing: SeriesItem? = null,
    val landed: () -> Float = { 1f },
    val rims: StageRims? = null,
    val landsWithDots: Boolean = true,
    val share: ((SeriesItem) -> Unit)? = null,
    val ownActions: OwnPostActions? = null,
    val toggle: () -> Unit,
) {
    private val fixedItems = items

    // The viewer's pager counts pages from its live list: keys and positions have to read that one, at measure and draw time.
    internal val pages: List<SeriesItem> get() = viewer?.items?.invoke() ?: fixedItems

    val items: List<SeriesItem> get() = viewer?.postsBeside(series?.id) ?: fixedItems
    val opened: Boolean get() = openedSize != null
    val press = MutableInteractionSource()
}

val LocalTileOpening = compositionLocalOf<TileOpening?> { null }

@Composable
internal fun Modifier.opensTile(label: String): Modifier {
    val opening = LocalTileOpening.current ?: return this
    return handCursor(!opening.opened)
        .clickable(interactionSource = opening.press, indication = null, onClick = opening.toggle)
        .semantics { contentDescription = label }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.ImageTile(url: String?) {
    val admitted = rememberArtStore().admit(url, { it }, artSidePx) { listOfNotNull(it) }
    Layers(admitted, { it }, Modifier.fillMaxSize()) { shown ->
        Art(shown, "broken_image", Modifier.fillMaxSize())
    }
}
