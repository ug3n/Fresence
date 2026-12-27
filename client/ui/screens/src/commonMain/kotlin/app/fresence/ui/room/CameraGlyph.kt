package app.fresence.ui.room

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.ui.platform.ClipCamera
import app.fresence.uikit.theme.Motion

private const val GLYPH_REST = 0.001f
private const val GLYPH_VIEWPORT = 24f
private const val GLYPH_BODY_STROKE = 2f
private const val GLYPH_SMILE_STROKE = 1.7f
private const val GLYPH_RIDGE_STROKE = 1.6f
private const val EYE_RADIUS = 0.95f
private const val SUN_RADIUS = 1.1f
private const val SMILE_SEGMENTS = 8
private const val RIDGE_FILL_START = 0.6f
private val LEFT_EYE = Offset(9.4f, 11.3f)
private val RIGHT_EYE = Offset(14.6f, 11.3f)
private val SUN = Offset(16.6f, 10f)
private val PEAK = Offset(9.8f, 11.6f)
private val RIDGE_VERTICES = listOf(Offset(5.6f, 17.6f), PEAK, Offset(12.8f, 15.6f), Offset(14.6f, 13.4f), Offset(18.4f, 17.6f))
private val RIDGE_POINTS = RIDGE_VERTICES.zipWithNext { a, b -> listOf(a, lerp(a, b, 0.5f)) }.flatten() + RIDGE_VERTICES.last()
private val SMILE_POINTS = List(SMILE_SEGMENTS + 1) { i ->
    val s = i / SMILE_SEGMENTS.toFloat()
    val a = Offset(9.2f, 15.3f)
    val c = Offset(12f, 17.6f)
    val b = Offset(14.8f, 15.3f)
    a * ((1 - s) * (1 - s)) + c * (2 * s * (1 - s)) + b * (s * s)
}
private val CameraSides = listOf(
    "M3,9.5 A2,2 0 0,1 5,7.5 H7.6 L9.2,5 H14.8 L16.4,7.5 H19",
    "M19,7.5 A2,2 0 0,1 21,9.5 V18",
    "M21,18 A2,2 0 0,1 19,20 H5",
    "M5,20 A2,2 0 0,1 3,18 V9.5",
)
private val CameraBody by lazy {
    PathParser()
        .parsePathString(CameraSides.first() + CameraSides.drop(1).joinToString("") { " " + it.substringAfter(' ') } + " Z")
        .toPath()
}

private const val SIDE_SAMPLES = 32
private const val FEATURES_GONE = 0.5f
private val FEATURES_PIVOT = Offset(12f, 14f)
private val CROSS_CENTER = Offset(12f, 12f)
private val CROSS_TIPS = listOf(Offset(6f, 6f), Offset(18f, 6f), Offset(18f, 18f), Offset(6f, 18f))
private val SidePoints by lazy { CameraSides.map { PathParser().parsePathString(it).toPath().samples(SIDE_SAMPLES) } }
private val CrossPoints = CROSS_TIPS.indices.map { i ->
    val from = CROSS_TIPS[i]
    val to = CROSS_TIPS[(i + 1) % CROSS_TIPS.size]
    List(SIDE_SAMPLES) { j ->
        val s = j / (SIDE_SAMPLES - 1f)
        if (s < 0.5f) lerp(from, CROSS_CENTER, s * 2) else lerp(CROSS_CENTER, to, s * 2 - 1)
    }
}

private fun Path.samples(count: Int): List<Offset> {
    val measure = PathMeasure().apply { setPath(this@samples, false) }
    return List(count) { measure.getPosition(measure.length * it / (count - 1)) }
}

@Composable
fun CameraGlyph(camera: ClipCamera, tint: () -> Color, modifier: Modifier = Modifier, size: Dp = 24.dp, cross: Boolean = false) {
    val morph = Motion.panel<Float>(GLYPH_REST)
    val back by animateFloatAsState(if (camera == ClipCamera.BACK) 1f else 0f, morph)
    val crossed by animateFloatAsState(if (cross) 1f else 0f, morph)
    CameraMorphGlyph({ back }, tint, modifier, size) { crossed }
}

@Composable
fun CameraMorphGlyph(back: () -> Float, tint: () -> Color, modifier: Modifier = Modifier, size: Dp = 24.dp, cross: () -> Float = { 0f }) {
    Canvas(modifier.size(size)) {
        scale(this.size.width / GLYPH_VIEWPORT, Offset.Zero) { drawCamera(back(), cross(), tint()) }
    }
}

private fun DrawScope.drawCamera(back: Float, cross: Float, tint: Color) {
    val line = Stroke(GLYPH_BODY_STROKE, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (cross == 0f) drawPath(CameraBody, tint, style = line) else drawPath(bodyToCross(cross), tint, style = line)
    val features = 1f - (cross / FEATURES_GONE).coerceAtMost(1f)
    if (features > 0f) scale(features, FEATURES_PIVOT) { drawFace(back, tint) }
}

private fun bodyToCross(t: Float) = Path().apply {
    SidePoints.flatten().zip(CrossPoints.flatten()).forEachIndexed { i, (body, cross) ->
        val at = lerp(body, cross, t)
        if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
    }
    close()
}

private fun DrawScope.drawFace(back: Float, tint: Color) {
    val leftEye = lerp(LEFT_EYE, PEAK, back)
    drawCircle(tint, EYE_RADIUS * (1f - back), leftEye)
    drawCircle(tint, lerp(EYE_RADIUS, SUN_RADIUS, back), lerp(RIGHT_EYE, SUN, back))

    val ridge = Path().apply {
        SMILE_POINTS.zip(RIDGE_POINTS).forEachIndexed { i, (smile, ridge) ->
            val at = lerp(smile, ridge, back)
            if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
        }
    }
    val width = lerp(GLYPH_SMILE_STROKE, GLYPH_RIDGE_STROKE, back)
    val solid = ((back - RIDGE_FILL_START) / (1f - RIDGE_FILL_START)).coerceIn(0f, 1f)
    drawPath(ridge, tint.copy(alpha = tint.alpha * solid), style = Fill)
    drawPath(ridge, tint, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val base = Path().apply {
        moveTo(RIDGE_POINTS.last().x, RIDGE_POINTS.last().y)
        lineTo(RIDGE_POINTS.first().x, RIDGE_POINTS.first().y)
    }
    drawPath(base, tint.copy(alpha = tint.alpha * solid), style = Stroke(width, cap = StrokeCap.Round))
}
