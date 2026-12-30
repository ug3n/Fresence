package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.animatedFill
import app.fresence.uikit.theme.Motion

const val VIEWER_FIGURE = "viewer_figure"

private val PlayheadSide = 24.dp
private val HeldSide = 29.dp
private val Mark = 17.dp
private val MarkRounding = 2.dp
private const val GLYPH_UNITS = 24f
private const val TURN_PER_CLIP = 720f

/**
 * Where the figure stands between the posts: the outline [width] wide around [centre], [film] is how much it is the frame of a film.
 * The playhead at [x] is [head] of its size.
 */
private data class FigurePose(val centre: Float, val width: Float, val page: Float, val film: Float, val x: Float, val head: Float, val played: Float) {
    val turned: Float get() = page * COOKIE_TURN
}

private class FigureRoom(val preview: Float, val film: Float, val edge: Float)

private fun figurePose(cells: List<PreviewCell>, unrolled: Float, filmed: (Int) -> Boolean, playedOf: (Int) -> Float, room: FigureRoom): FigurePose? {
    val all = cells.fold(0f) { sum, cell -> sum + cell.weight }
    if (all <= 0f) return null
    var centre = 0f
    var width = 0f
    var page = 0f
    var film = 0f
    cells.forEach { cell ->
        val share = cell.weight / all
        val open = if (filmed(cell.at)) unrolled else 0f
        centre += share * cell.centre
        width += share * lerp(room.preview, room.film, open)
        page += share * cell.at
        film += share * open
    }
    // The playhead belongs to one post and is gone by the half way to another, so it never travels between two films.
    val leading = cells.maxBy { it.weight }
    val open = if (filmed(leading.at)) unrolled else 0f
    val played = playedOf(leading.at)
    val head = open * (2 * leading.weight / all - 1).coerceAtLeast(0f)
    val x = if (open > 0f) leading.playheadAt(played, room.edge) else centre
    return FigurePose(centre, width, page, film, x, head, played)
}

/** The outline of the current post: a cookie that rolls over the previews and opens into the frame of a film, where a smaller one is the playhead. */
@Composable
internal fun RowFigure(
    posts: List<SeriesItem>,
    cells: () -> List<PreviewCell>,
    film: Float,
    unrolled: () -> Float,
    playback: SeriesPlayback?,
    visited: (String) -> SeriesPlayback?,
) {
    val latestPosts by rememberUpdatedState(posts)
    val grip = animateFloatAsState(if (playback?.gripped == true) 1f else 0f, Motion.panel(Motion.RestFraction))
    val paused = animateFloatAsState(if (playback != null && (playback.paused || playback.ended)) 1f else 0f, Motion.panel(Motion.RestFraction))
    val fill = playback?.let { of -> key(of, of.restarts) { animatedFill({ of.progress }, METER_FRAME_STEP, { of.seeking }) } }
    val density = LocalDensity.current
    val room = remember(density, film) { with(density) { FigureRoom(WidePreview.toPx(), film, FilmEdge.toPx()) } }
    val pose = remember(cells, fill, room) {
        derivedStateOf {
            figurePose(
                cells(),
                unrolled(),
                filmed = { latestPosts.getOrNull(it)?.hasFilm == true },
                playedOf = { at ->
                    val id = latestPosts.getOrNull(at)?.id
                    if (id == playback?.id) fill?.value ?: 0f else id?.let(visited)?.progressOnReturn ?: 0f
                },
                room,
            )
        }
    }
    val outline = Modifier.cookieOutline(MaterialTheme.colorScheme.primary) {
        pose.value?.let {
            val top = PreviewInset.toPx()
            val frame = Rect(it.centre - it.width / 2, top, it.centre + it.width / 2, top + PreviewHeight.toPx())
            CookiePose(frame, PreviewCorner.toPx(), WidePreview.toPx(), cookie = 1f - it.film, it.turned)
        }
    }
    Box(Modifier.fillMaxSize().then(outline)) {
        Playhead({ pose.value }, { grip.value }) { paused.value }
    }
}

@Composable
private fun Playhead(pose: () -> FigurePose?, grip: () -> Float, paused: () -> Float) {
    val color = MaterialTheme.colorScheme.primary
    Box(
        Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
            .graphicsLayer {
                translationX = (pose()?.x ?: 0f) - size.width / 2
                translationY = (ScreenRowHeight.toPx() - size.height) / 2
            }
            .size(HeldSide)
            .testTag(VIEWER_FIGURE)
            .semantics { hideFromAccessibility() }
            .drawBehind {
                val now = pose()?.takeIf { it.head > 0f } ?: return@drawBehind
                val side = now.head * lerp(PlayheadSide.toPx(), HeldSide.toPx(), grip())
                drawPath(cookiePath(Rect(size.center, side / 2), side / 2, side, cookie = 1f - paused(), now.turned + now.played * TURN_PER_CLIP), color)
            },
        contentAlignment = Alignment.Center,
    ) { PlayheadMark({ pose()?.head ?: 0f }, paused) }
}

@Composable
private fun PlayheadMark(head: () -> Float, paused: () -> Float) {
    val latest by rememberUpdatedState(head)
    val shown by remember { derivedStateOf { latest() > 0f } }
    if (!shown) return
    val ink = MaterialTheme.colorScheme.onPrimary
    val grown = Modifier.graphicsLayer {
        scaleX = head()
        scaleY = scaleX
    }
    val glyph = Modifier.size(Mark).then(grown).drawWithCache {
        val shape = pauseToPlay(paused(), size.width)
        val rounding = Stroke(MarkRounding.toPx(), join = StrokeJoin.Round)
        onDrawBehind {
            drawPath(shape, ink)
            drawPath(shape, ink, style = rounding)
        }
    }
    Box(glyph) {}
}

private class GlyphHalf(val pause: List<Offset>, val play: List<Offset>)

private val GlyphHalves = listOf(
    GlyphHalf(
        pause = listOf(Offset(7f, 6f), Offset(9.5f, 6f), Offset(9.5f, 18f), Offset(7f, 18f)),
        play = listOf(Offset(8.5f, 6.5f), Offset(13f, 9.36f), Offset(13f, 14.64f), Offset(8.5f, 17.5f)),
    ),
    GlyphHalf(
        pause = listOf(Offset(14.5f, 6f), Offset(17f, 6f), Offset(17f, 18f), Offset(14.5f, 18f)),
        play = listOf(Offset(13f, 9.36f), Offset(17.15f, 12f), Offset(17.15f, 12f), Offset(13f, 14.64f)),
    ),
)

private fun pauseToPlay(played: Float, side: Float) = Path().apply {
    val unit = side / GLYPH_UNITS
    GlyphHalves.forEach { half ->
        half.pause.forEachIndexed { at, from ->
            val corner = lerp(from, half.play[at], played) * unit
            if (at == 0) moveTo(corner.x, corner.y) else lineTo(corner.x, corner.y)
        }
        close()
    }
}
