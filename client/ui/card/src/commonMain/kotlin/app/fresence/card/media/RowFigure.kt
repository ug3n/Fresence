@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.animatedFill
import app.fresence.uikit.theme.Motion

const val VIEWER_FIGURE = "viewer_figure"

private val CountedSide = 34.dp
private val HeldSide = 44.dp
private val LiftedSide = 68.dp
private val CountedAboveFoot = 4.dp
private val LiftedOverMiddle = 82.dp
private val Mark = 24.dp
private val MarkRounding = 2.dp
private const val GLYPH_UNITS = 24f
private val BarWidth = 4.dp
private val BarOver = 4.dp
private const val TURN_PER_POST = 80f
private const val TURN_PER_CLIP = 720f
private const val COUNTED_TEXT = 0.64f
private const val TIME_TEXT = 0.9f

private val Resting by lazy { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Circle) }

/** Where the figure stands between the posts: [film] is how much it is the playhead of a clip, [whole] how much it is one post's. */
private data class FigurePose(val x: Float, val page: Float, val film: Float, val played: Float, val post: Int, val whole: Float)

private fun figurePose(cells: List<PreviewCell>, unrolled: Float, filmed: (Int) -> Boolean, playing: Int, played: Float, edge: Float): FigurePose {
    var all = 0f
    var x = 0f
    var page = 0f
    var film = 0f
    cells.forEach { cell ->
        val clip = filmed(cell.at)
        val stands = if (clip) lerp(cell.centre, cell.playheadAt(if (cell.at == playing) played else 0f, edge), unrolled) else cell.centre
        all += cell.weight
        x += cell.weight * stands
        page += cell.weight * cell.at
        if (clip) film += cell.weight * unrolled
    }
    if (all <= 0f) return FigurePose(0f, 0f, 0f, 0f, 0, 0f)
    val nearest = cells.maxBy { it.weight }
    return FigurePose(x / all, page / all, film / all, played, nearest.at, (2 * nearest.weight / all - 1).coerceIn(0f, 1f))
}

/** The one figure of the row: the number of the current post, the playhead of its clip, and the readout lifted over a scrub. */
@Composable
internal fun RowFigure(posts: List<SeriesItem>, cells: () -> List<PreviewCell>, unrolled: () -> Float, playback: SeriesPlayback?, playing: Int) {
    val latestPosts by rememberUpdatedState(posts)
    val latestPlaying by rememberUpdatedState(playing)
    val grip = animateFloatAsState(if (playback?.gripped == true) 1f else 0f, Motion.panel(Motion.RestFraction))
    val paused = animateFloatAsState(if (playback != null && (playback.paused || playback.ended)) 1f else 0f, Motion.panel(Motion.RestFraction))
    val fill = playback?.let { of -> key(of) { animatedFill({ of.progress }, METER_FRAME_STEP, { of.seeking }) } }
    val density = LocalDensity.current
    val edge = with(density) { FilmEdge.toPx() }
    val pose = remember(cells, fill, edge) {
        derivedStateOf {
            figurePose(cells(), unrolled(), { latestPosts.getOrNull(it)?.hasFilm == true }, latestPlaying, fill?.value ?: 0f, edge)
        }
    }
    val lift = { maxOf(1f - unrolled(), grip.value).coerceIn(0f, 1f) }
    Box(Modifier.fillMaxSize()) {
        FilmBar { pose.value.let { it.x to it.film * lift() } }
        Figure(playback, posts.size > 1, { pose.value }, lift, { grip.value }) { paused.value }
    }
}

@Composable
private fun Figure(playback: SeriesPlayback?, counted: Boolean, pose: () -> FigurePose, lift: () -> Float, grip: () -> Float, paused: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    Box(
        Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
            .graphicsLayer {
                val middle = ScreenRowHeight.toPx() / 2
                val resting = lerp(ScreenRowHeight.toPx() - CountedAboveFoot.toPx(), middle, pose().film)
                translationX = pose().x - size.width / 2
                translationY = lerp(resting, middle - LiftedOverMiddle.toPx(), lift()) - size.height / 2
            }
            .size(LiftedSide)
            .testTag(VIEWER_FIGURE)
            .semantics(mergeDescendants = true) { hideFromAccessibility() }
            .drawWithCache {
                val shape = Resting.unitPath(paused() * (1f - lift()))
                onDrawBehind {
                    val now = pose()
                    val side = lerp(lerp(CountedSide.toPx(), HeldSide.toPx(), now.film), LiftedSide.toPx(), lift())
                    withTransform({
                        translate((size.width - side) / 2, (size.height - side) / 2)
                        rotate(now.page * TURN_PER_POST + now.played * now.film * TURN_PER_CLIP, Offset(side / 2, side / 2))
                        scale(side, side, Offset.Zero)
                    }) { drawPath(shape, colors.primary) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
            if (counted) FigureNumber(pose, lift)
            if (playback != null) FigureTime(playback, pose, lift, grip)
        }
        FigureMark(pose, lift, paused)
    }
}

@Composable
private fun FigureNumber(pose: () -> FigurePose, lift: () -> Float) {
    val latest by rememberUpdatedState(pose)
    val shown by remember { derivedStateOf { latest().film < 0.5f } }
    val number by remember { derivedStateOf { latest().post + 1 } }
    if (!shown) return
    FigureText("$number", { lerp(COUNTED_TEXT, 1f, lift()) }) {
        lerp(pose().whole, 1f, lift()) * (1f - 2 * pose().film).coerceAtLeast(0f)
    }
}

@Composable
private fun FigureTime(playback: SeriesPlayback, pose: () -> FigurePose, lift: () -> Float, grip: () -> Float) {
    val latest by rememberUpdatedState(pose)
    val held by rememberUpdatedState(grip)
    val shown by remember { derivedStateOf { held() > 0f && latest().film > 0.5f } }
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    if (!shown) return
    FigureText("$seconds", { lerp(COUNTED_TEXT, 1f, lift()) * TIME_TEXT }) {
        grip() * (2 * pose().film - 1f).coerceAtLeast(0f)
    }
}

@Composable
private fun FigureText(text: String, scale: () -> Float, seen: () -> Float) {
    Text(
        text,
        Modifier.graphicsLayer {
            scaleX = scale()
            scaleY = scaleX
            alpha = seen().coerceIn(0f, 1f)
        },
        color = MaterialTheme.colorScheme.onPrimary,
        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun FigureMark(pose: () -> FigurePose, lift: () -> Float, paused: () -> Float) {
    val latest by rememberUpdatedState(pose)
    val shown by remember { derivedStateOf { latest().film > 0.5f } }
    if (!shown) return
    val ink = MaterialTheme.colorScheme.onPrimary
    val seen = { (2 * pose().film * (1f - lift()) - 1f).coerceIn(0f, 1f) }
    val glyph = Modifier.size(Mark).graphicsLayer { alpha = seen() }.drawWithCache {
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

@Composable
private fun FilmBar(at: () -> Pair<Float, Float>) {
    val color = MaterialTheme.colorScheme.primary
    val bar = Modifier.fillMaxSize().drawBehind {
        val (x, seen) = at()
        if (seen <= 0f) return@drawBehind
        val over = BarOver.toPx() - BarWidth.toPx() / 2
        drawLine(color, Offset(x, -over), Offset(x, size.height + over), BarWidth.toPx(), StrokeCap.Round, alpha = seen)
    }
    Box(bar) {}
}

private fun Morph.unitPath(progress: Float): Path = Path().apply {
    asCubics(progress).forEachIndexed { at, cubic ->
        if (at == 0) moveTo(cubic.anchor0X, cubic.anchor0Y)
        cubicTo(cubic.control0X, cubic.control0Y, cubic.control1X, cubic.control1Y, cubic.anchor1X, cubic.anchor1Y)
    }
    close()
}
