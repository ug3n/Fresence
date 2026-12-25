@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.geometry.GridSize
import app.fresence.card.motion.ScreenPresence
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.card.resources.Res
import app.fresence.card.resources.season_days
import app.fresence.card.resources.season_greeting
import app.fresence.card.resources.season_hours
import app.fresence.card.sky.BACK_DEPTH
import app.fresence.card.sky.DRIFT_LEVEL
import app.fresence.card.sky.DriftLine
import app.fresence.card.sky.FIR_X
import app.fresence.card.sky.FLAKE_TURN
import app.fresence.card.sky.GRAIN_ROUNDNESS
import app.fresence.card.sky.Mote
import app.fresence.card.sky.Snowstorm
import app.fresence.card.sky.at
import app.fresence.model.WidgetView
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.LocalZone
import app.fresence.uikit.eachFrame
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.now
import app.fresence.uikit.rememberFed
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class Shakes(val jerks: Flow<Offset>, val byTouch: Boolean)

val LocalShakes = staticCompositionLocalOf { Shakes(emptyFlow(), byTouch = false) }

private const val SEGMENTS = 10
private val Tangerine = Color(0xFFF08A24)
private val TangerinePith = Color(0xFFFFE3C2)
private val TangerineInk = Color(0xFF5A2A00)
private val Leaf = Color(0xFF4E8A3E)
private val LeafDark = Color(0xFF2F5E26)
private val FirGreen = Color(0xFF2E7D4F)
private val BulbLit = Color(0xFFFFC94D)
private val SeasonInset = 12.dp
private const val NANOS = 1_000_000_000f
private const val TAP_JERK_Y = -1f
private const val GLASS_SHADE = 0.07f
private const val HERO_MIN_SCALE = 0.4f
private const val GLOBE_TEXT_WIDTH = 0.72f
private const val TANGERINE_TEXT_WIDTH = 0.4f
private const val FIR_TEXT_WIDTH = 0.5f
private const val DAYS = 31

val Widget.seasonSize: GridSize?
    get() = when (shownForm) {
        Form.FORM_GLOBE, Form.FORM_TANGERINE -> GridSize(2, 2)
        Form.FORM_FIR -> GridSize(3, 3)
        else -> null
    }

val ColorScheme.globeGlass: Color get() = onSurface.copy(alpha = GLASS_SHADE).compositeOver(secondaryContainer)

val Widget.seasonShape: TileShape
    get() = if (shownForm == Form.FORM_TANGERINE) TileShape.TILE_SHAPE_CIRCLE else TileShape.TILE_SHAPE_ROUNDED

private class CountText(val value: String, val unit: String, val keepsake: Boolean, val passed: Int)

@Composable
private fun countText(year: Int): CountText = when (val count = newYearCount(now(), LocalZone.current, year)) {
    is NewYearCount.Days -> CountText("${count.days}", pluralStringResource(Res.plurals.season_days, count.days), false, (DAYS - count.days).coerceIn(0, DAYS))
    is NewYearCount.Hours -> CountText("${count.hours}", pluralStringResource(Res.plurals.season_hours, count.hours), false, DAYS - 1)
    is NewYearCount.Keepsake -> CountText("${count.year}", "", true, DAYS)
}

@Composable
fun SeasonTile(view: WidgetView, modifier: Modifier = Modifier) {
    val widget = view.widget
    val year = widget.season?.year ?: return
    val count = countText(year)
    Box(modifier.fillMaxSize()) {
        when (widget.shownForm) {
            Form.FORM_TANGERINE -> TangerineTile(count)
            Form.FORM_FIR -> FirTile(count)
            else -> GlobeTile(count)
        }
    }
}

@Composable
private fun Hero(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    color,
    style = MaterialTheme.typography.displaySmall.copy(
        fontWeight = FontWeight.Black,
        letterSpacing = (-0.04).em,
        fontFeatureSettings = "tnum",
        fontSize = size,
        lineHeight = size,
    ),
    maxLines = 1,
    overflow = TextOverflow.Clip,
    autoSize = TextAutoSize.StepBased(minFontSize = size * HERO_MIN_SCALE, maxFontSize = size),
)

@Composable
private fun Small(text: String, color: Color, modifier: Modifier = Modifier, maxLines: Int = 1) =
    Text(text, modifier, color, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End, maxLines = maxLines, overflow = TextOverflow.Clip)

private fun RoundedPolygon.pathAt(center: Offset, size: Float, degrees: Float = 0f): Path {
    val b = calculateBounds()
    val scale = size / max(b[2] - b[0], b[3] - b[1])
    val cx = (b[0] + b[2]) / 2
    val cy = (b[1] + b[3]) / 2
    val rad = degrees * PI.toFloat() / 180f
    val cs = cos(rad)
    val sn = sin(rad)
    fun at(x: Float, y: Float) = Offset(center.x + ((x - cx) * cs - (y - cy) * sn) * scale, center.y + ((x - cx) * sn + (y - cy) * cs) * scale)
    return Path().apply {
        cubics.forEachIndexed { i, c ->
            val a0 = at(c.anchor0X, c.anchor0Y)
            if (i == 0) moveTo(a0.x, a0.y)
            val c0 = at(c.control0X, c.control0Y)
            val c1 = at(c.control1X, c.control1Y)
            val a1 = at(c.anchor1X, c.anchor1Y)
            cubicTo(c0.x, c0.y, c1.x, c1.y, a1.x, a1.y)
        }
        close()
    }
}

private class Globe(val storm: Snowstorm, val presence: ScreenPresence, val touches: MutableSharedFlow<Offset>)

@Composable
private fun rememberGlobe(): Globe {
    val storm = remember { Snowstorm() }
    val touches = remember { MutableSharedFlow<Offset>(extraBufferCapacity = 4) }
    val shakes = LocalShakes.current
    val presence = rememberScreenPresence()
    val motion = tileMotion()
    val moves = rememberFed(presence, motion) { motion && presence.visible }
    LaunchedEffect(storm, shakes, moves) {
        if (!moves) return@LaunchedEffect
        val play = suspend { eachFrame({ storm.moving }) { nanos -> storm.advance(nanos / NANOS) } }
        var playing = if (storm.moving) launch { play() } else null
        merge(shakes.jerks, touches).collect { jerk ->
            storm.shake(jerk.x, jerk.y)
            if (playing?.isActive != true) playing = launch { play() }
        }
    }
    return remember(storm, presence, touches) { Globe(storm, presence, touches) }
}

@Composable
private fun BoxScope.GlobeTile(count: CountText) {
    val scheme = MaterialTheme.colorScheme
    val glass = scheme.globeGlass
    val snow = if (scheme.surface.luminance() < 0.5f) scheme.onSurface else scheme.surfaceBright
    val globe = rememberGlobe()
    val storm = globe.storm
    val touch = LocalShakes.current.byTouch && tileMotion()
    val shakeByTouch = if (!touch) {
        Modifier
    } else {
        Modifier
            .pointerInput(globe) { detectTapGestures { globe.touchShake(Offset(0f, TAP_JERK_Y)) } }
            .gestureOwner(
                globe,
                remember(globe) { GestureHandlers(onEnd = { effect, drag -> if (effect == GestureEffect.Released) globe.touchShake(drag.travel) }) },
                requireUnconsumed = false,
                claims = true,
                mouseSlop = true,
            )
    }
    Canvas(Modifier.fillMaxSize().then(globe.presence.tracker).then(shakeByTouch).padding(10.dp)) {
        storm.tick
        val r = min(size.width, size.height) * 0.46f
        val c = Offset(size.width / 2, r)
        fun at(x: Float, y: Float) = Offset(c.x + r * x, c.y + r * y)
        val ball = Path().apply { addOval(Rect(c, r)) }
        drawPath(ball, glass)
        clipPath(ball) {
            drawPath(
                Path().apply {
                    moveTo(c.x - r, c.y + r)
                    DriftLine.forEach { p -> at(p.x, p.y + storm.dig(p.x)).let { lineTo(it.x, it.y) } }
                    lineTo(c.x + r, c.y + r)
                    close()
                },
                snow,
            )
            storm.grains.forEach { if (it.depth < BACK_DEPTH) grain(it, lerp(snow, glass, 0.35f), at(it.x, it.y), r * 0.8f) }
            val base = at(FIR_X, DRIFT_LEVEL + 0.04f)
            fir(FirGreen, base, r * 0.44f)
            drawPath(MaterialShapes.SoftBurst.pathAt(Offset(base.x, base.y - r * 0.44f), r * 0.12f), BulbLit)
            storm.grains.forEach { if (it.depth >= BACK_DEPTH) grain(it, snow, at(it.x, it.y), r) }
            storm.flakes.forEach { f ->
                val home = f.spot!!
                drawPath(MaterialShapes.Flower.pathAt(at(f.x, f.y), r * f.size, home.turn + (f.x - home.x + f.y - home.y) * FLAKE_TURN), snow)
            }
        }
        drawRoundRect(scheme.secondary, Offset(c.x - r * 0.7f, c.y + r * 0.86f), Size(r * 1.4f, size.height - c.y - r * 0.86f), CornerRadius(r * 0.16f))
    }
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 26.dp).fillMaxWidth(GLOBE_TEXT_WIDTH),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        Hero(count.value, if (count.keepsake) 34.sp else 44.sp, scheme.onSecondaryContainer, Modifier.weight(1f, fill = false))
        if (count.unit.isNotEmpty()) Small(count.unit, scheme.onSecondaryContainer.copy(alpha = 0.8f), Modifier.padding(start = 2.dp, bottom = 6.dp))
    }
}

private fun DrawScope.grain(m: Mote, color: Color, p: Offset, r: Float) {
    val w = r * m.size
    val h = w * (GRAIN_ROUNDNESS + (1 - GRAIN_ROUNDNESS) * abs(cos(m.angle)))
    rotate(m.phase * 57.3f, p) { drawOval(color, Offset(p.x - w / 2, p.y - h / 2), Size(w, h)) }
}

private fun DrawScope.fir(color: Color, base: Offset, h: Float) {
    listOf(0f to 1f, 0.28f to 0.8f, 0.52f to 0.6f).forEach { (lift, scale) ->
        drawPath(MaterialShapes.Triangle.pathAt(Offset(base.x, base.y - h * (0.28f + lift)), h * 0.62f * scale), color)
    }
}

@Composable
private fun BoxScope.TangerineTile(count: CountText) {
    val eaten = SEGMENTS * count.passed / DAYS
    Canvas(Modifier.fillMaxSize().padding(8.dp)) {
        val c = center
        val r = min(size.width, size.height) / 2 * 0.9f
        drawCircle(Tangerine, r, c)
        drawCircle(TangerinePith, r * 0.9f, c)
        val tipR = r * 0.5f
        val outer = r * 0.84f
        val sweep = 360f / SEGMENTS
        fun at(radius: Float, deg: Float) = Offset(c.x + radius * cos(deg * PI.toFloat() / 180f), c.y + radius * sin(deg * PI.toFloat() / 180f))
        for (i in 0 until SEGMENTS) {
            val mid = -90f + (i + 0.5f) * sweep
            val a0 = mid - sweep / 2 + 4f
            val a1 = mid + sweep / 2 - 4f
            val tip = at(tipR, mid)
            val drop = Path().apply {
                moveTo(tip.x, tip.y)
                val p0 = at(r * 0.6f, a0 - 2f)
                val p1 = at(outer * 0.97f, a0)
                val e0 = at(outer, a0 + 3f)
                cubicTo(p0.x, p0.y, p1.x, p1.y, e0.x, e0.y)
                arcTo(Rect(c, outer), a0 + 3f, a1 - a0 - 6f, false)
                val q0 = at(outer * 0.97f, a1)
                val q1 = at(r * 0.6f, a1 + 2f)
                cubicTo(q0.x, q0.y, q1.x, q1.y, tip.x, tip.y)
                close()
            }
            val gone = i < eaten
            drawPath(drop, if (gone) lerp(TangerinePith, Tangerine, 0.2f) else Tangerine)
            if (!gone) drawCircle(lerp(Tangerine, TangerinePith, 0.45f), r * 0.03f, at(outer * 0.72f, mid - sweep * 0.12f))
        }
        leaf(Offset(c.x, c.y - r * 0.96f), r * 0.9f)
    }
    Column(Modifier.align(Alignment.Center).fillMaxWidth(TANGERINE_TEXT_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Hero(count.value, if (count.keepsake) 18.sp else 28.sp, TangerineInk)
        if (count.unit.isNotEmpty()) Small(count.unit, TangerineInk.copy(alpha = 0.75f))
    }
}

private fun DrawScope.leaf(stem: Offset, r: Float) {
    drawLine(LeafDark, stem, Offset(stem.x, stem.y - r * 0.1f), r * 0.06f, StrokeCap.Round)
    val tip = Offset(stem.x + r * 0.36f, stem.y - r * 0.2f)
    val blade = Path().apply {
        moveTo(stem.x + r * 0.02f, stem.y - r * 0.08f)
        quadraticTo(stem.x + r * 0.12f, stem.y - r * 0.32f, tip.x, tip.y)
        quadraticTo(stem.x + r * 0.22f, stem.y + r * 0.04f, stem.x + r * 0.02f, stem.y - r * 0.08f)
        close()
    }
    drawPath(blade, Leaf)
    drawLine(LeafDark, Offset(stem.x + r * 0.06f, stem.y - r * 0.1f), Offset(tip.x - r * 0.06f, tip.y + r * 0.03f), r * 0.02f, StrokeCap.Round)
}

private val Ornaments = listOf(
    MaterialShapes.Circle,
    MaterialShapes.Cookie4Sided,
    MaterialShapes.Clover4Leaf,
    MaterialShapes.Gem,
    MaterialShapes.Sunny,
    MaterialShapes.Cookie6Sided,
    MaterialShapes.Pentagon,
)

@Composable
private fun BoxScope.FirTile(count: CountText) {
    val lit = MaterialTheme.colorScheme.primary
    val off = LocalContentColor.current.copy(alpha = 0.14f)
    Canvas(Modifier.fillMaxSize().padding(SeasonInset)) {
        val rows = 7
        val step = min(size.width * 0.62f / rows, size.height / (rows + 2.4f))
        val dot = step * 0.78f
        val axis = size.width * 0.36f
        val top = (size.height - step * (rows + 2.2f)) / 2 + step * 1.2f
        drawPath(MaterialShapes.SoftBurst.pathAt(Offset(axis, top - step * 0.85f), step * 1.3f), if (count.keepsake) lit else off)
        var day = 1
        for (row in rows downTo 1) {
            val y = top + (row - 1) * step + step * 0.45f
            val startX = axis - (row - 1) * step / 2
            for (k in 0 until row) {
                val today = day == count.passed + 1 && !count.keepsake
                val shape = Ornaments[(day * 3) % Ornaments.size]
                val color = if (day <= count.passed) {
                    lit
                } else if (today) {
                    lit.copy(alpha = 0.45f)
                } else {
                    off
                }
                drawPath(shape.pathAt(Offset(startX + k * step, y), dot, day * 23f), color)
                day++
            }
        }
        drawRoundRect(off, Offset(axis - step * 0.35f, top + rows * step), Size(step * 0.7f, step * 1.2f), CornerRadius(step * 0.3f))
    }
    Column(Modifier.align(Alignment.TopEnd).padding(SeasonInset).fillMaxWidth(FIR_TEXT_WIDTH), horizontalAlignment = Alignment.End) {
        Hero(count.value, if (count.keepsake) 40.sp else 52.sp, LocalContentColor.current)
        Small(count.unit.ifEmpty { stringResource(Res.string.season_greeting) }, LocalContentColor.current.copy(alpha = 0.7f), maxLines = 2)
    }
}

private fun Globe.touchShake(drag: Offset) {
    val length = sqrt(drag.x * drag.x + drag.y * drag.y)
    if (length > 0f) touches.tryEmit(Offset(drag.x / length, drag.y / length))
}
