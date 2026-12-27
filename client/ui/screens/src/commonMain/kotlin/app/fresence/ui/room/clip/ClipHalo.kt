package app.fresence.ui.room.clip

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import app.fresence.ui.room.sticker.draw
import app.fresence.uikit.theme.Motion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

internal const val CLIP_HALO_TAG = "clip-halo"

// Telegram's record button waves: DrKLO/Telegram BlobDrawable and ChatActivityEnterView.RecordCircle, drawn around a 41 dp circle.
private const val TELEGRAM_CIRCLE_DP = 41f
private const val MIN_SPEED = 0.8f
private const val MAX_SPEED = 8.2f
private const val SCALE_BIG_MIN = 0.878f
private const val SCALE_SMALL_MIN = 0.926f
private const val AMPLITUDE_SCALE = 1.4f
private const val ALPHA_BIG = 0.30f
private const val ALPHA_SMALL = 0.15f
private const val FORM_MAX = 0.6f
private const val FRAME_MS = 1000f / 60f
private const val LONGEST_STEP_MS = 100f
private const val HALO_SPAN = 4

// CameraX buffer peak on a Pixel 6 Pro and a OnePlus 11: quiet room 0.0015, a noisy PC 0.005, speech at 20-30 cm 0.025 median, 0.06 at the 90th percentile.
private const val PEAK_TO_TELEGRAM = 12.5f

internal fun haloLevel(peak: Float, dead: Boolean): Float = if (dead) 0f else (peak * PEAK_TO_TELEGRAM).coerceIn(0f, 1f)

private class Blob(private val n: Int, private val minRadius: Float, private val maxRadius: Float, private val riseMs: Float, private val fallMs: Float) {
    private val random = Random(n)
    private val radius = FloatArray(n)
    private val angle = FloatArray(n)
    private val radiusNext = FloatArray(n)
    private val angleNext = FloatArray(n)
    private val progress = FloatArray(n)
    private val speed = FloatArray(n)
    private val handle = (4.0 / 3.0 * tan(PI / (2 * n))).toFloat()
    private val path = Path()
    var amplitude = 0f
        private set
    private var target = 0f
    private var step = 0f

    init {
        for (i in 0 until n) {
            generate(radius, angle, i)
            generate(radiusNext, angleNext, i)
        }
    }

    private fun spread() = abs(random.nextInt(-99, 100) / 100f)

    private fun generate(r: FloatArray, a: FloatArray, i: Int) {
        r[i] = minRadius + spread() * (maxRadius - minRadius)
        a[i] = 360f / n * i + random.nextInt(-99, 100) / 100f * (360f / n * 0.05f)
        speed[i] = 0.017f + 0.003f * spread()
    }

    fun aim(value: Float) {
        target = value
        step = (target - amplitude) / if (target > amplitude) riseMs else fallMs
    }

    fun advance(dtMs: Float, speedScale: Float) {
        if (amplitude != target) amplitude = if (step > 0) min(amplitude + step * dtMs, target) else max(amplitude + step * dtMs, target)
        val frames = dtMs / FRAME_MS
        for (i in 0 until n) {
            progress[i] += (speed[i] * MIN_SPEED + amplitude * speed[i] * MAX_SPEED * speedScale) * frames
            if (progress[i] >= 1f) {
                progress[i] = 0f
                radius[i] = radiusNext[i]
                angle[i] = angleNext[i]
                generate(radiusNext, angleNext, i)
            }
        }
    }

    fun DrawScope.draw(unit: Float, color: Color) {
        path.reset()
        for (i in 0 until n) {
            val next = (i + 1) % n
            val r1 = (radius[i] + (radiusNext[i] - radius[i]) * progress[i]) * unit
            val r2 = (radius[next] + (radiusNext[next] - radius[next]) * progress[next]) * unit
            val a1 = (angle[i] + (angleNext[i] - angle[i]) * progress[i]) * PI.toFloat() / 180f
            val a2 = (angle[next] + (angleNext[next] - angle[next]) * progress[next]) * PI.toFloat() / 180f
            val l = handle * (min(r1, r2) + abs(r1 - r2) / 2f)
            val start = point(a1, r1, 0f)
            val startHandle = point(a1, r1, l)
            val endHandle = point(a2, r2, -l)
            val end = point(a2, r2, 0f)
            if (i == 0) path.moveTo(start.x, start.y)
            path.cubicTo(startHandle.x, startHandle.y, endHandle.x, endHandle.y, end.x, end.y)
        }
        path.close()
        drawPath(path, color)
    }

    private fun DrawScope.point(a: Float, r: Float, along: Float) = center + Offset(along * cos(a) + r * sin(a), along * sin(a) - r * cos(a))
}

@Composable
internal fun ClipHalo(levels: ClipLevels, recording: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val enter by animateFloatAsState(if (recording) 1f else 0f, Motion.crossfade())
    val gone by remember { derivedStateOf { enter == 0f } }
    if (gone) return
    val big = remember { Blob(12, 50f, 50f + 12f * FORM_MAX, riseMs = 100f + 300f * 0.35f, fallMs = 100f + 500f * 0.35f) }
    val small = remember { Blob(11, 47f, 47f + 15f * FORM_MAX, riseMs = 100f + 400f * 0.55f, fallMs = 100f + 500f * 0.55f) }
    val level by rememberUpdatedState(haloLevel(levels.peak, levels.micDead))
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(big, small) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000f).coerceAtMost(LONGEST_STEP_MS)
            big.aim(level)
            small.aim(level)
            big.advance(dt, 1.01f)
            small.advance(dt, 1.02f)
            last = now
            frame = now
        }
    }
    Canvas(modifier.size(ClipRecordSize * HALO_SPAN).testTag(CLIP_HALO_TAG)) {
        frame
        val unit = ClipRecordSize.toPx() / 2 / TELEGRAM_CIRCLE_DP
        scale(enter * (SCALE_BIG_MIN + AMPLITUDE_SCALE * big.amplitude)) { with(big) { draw(unit, colors.error.copy(alpha = ALPHA_BIG)) } }
        scale(enter * (SCALE_SMALL_MIN + AMPLITUDE_SCALE * small.amplitude)) { with(small) { draw(unit, colors.error.copy(alpha = ALPHA_SMALL)) } }
    }
}
