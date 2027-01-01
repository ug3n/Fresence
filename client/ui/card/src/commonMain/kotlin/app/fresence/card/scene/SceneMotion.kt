package app.fresence.card.scene

import androidx.compose.animation.core.SpringSpec
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import app.fresence.uikit.theme.Motion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

internal class SceneTime(var seconds: Float = 0f, var wallMs: Long = 0L)

private const val MAX_STEP = 1f / 120f
private const val POINT_REST = 0.001f
private const val GAP_TOLERANCE = 0.005f
private const val CHROMA_STEP = 0.1f
private const val DARK_LUMINANCE = 0.5f

internal class Lag {
    var value = 0f
        private set
    var velocity = 0f
        private set

    val resting: Boolean get() = value == 0f && velocity == 0f

    fun add(distance: Float) {
        value += distance
    }

    fun step(dt: Float, spec: SpringSpec<Float>, rest: Float) {
        if (resting) return
        var left = dt
        val friction = 2 * spec.dampingRatio * sqrt(spec.stiffness)
        while (left > 0f) {
            val h = minOf(left, MAX_STEP)
            velocity += (-spec.stiffness * value - friction * velocity) * h
            value += velocity * h
            left -= h
        }
        if (abs(value) < rest && abs(velocity) < rest * 10) {
            value = 0f
            velocity = 0f
        }
    }
}

internal fun Num.at(time: SceneTime): Float = when (this) {
    is Num.Rest -> value

    is Num.Loop -> {
        val turn = time.seconds / seconds + phase
        val p = turn - floor(turn)
        when (ease) {
            LoopEase.SMOOTH -> keys.periodic(p)
            LoopEase.LINEAR -> keys.linear(p)
            LoopEase.STEP -> keys[(p * keys.size).toInt().coerceAtMost(keys.size - 1)]
        }
    }

    is Num.Span -> {
        val length = (endMs - startMs).coerceAtLeast(1)
        from + (to - from) * ((time.wallMs - startMs).toDouble() / length).toFloat().coerceIn(0f, 1f)
    }
}

private fun List<Float>.linear(p: Float): Float {
    if (size < 2) return first()
    val at = p * (size - 1)
    val i = at.toInt().coerceAtMost(size - 2)
    return this[i] + (this[i + 1] - this[i]) * (at - i)
}

private fun List<Float>.periodic(p: Float): Float {
    if (size == 1) return first()
    if (size == 2) return (this[0] + this[1]) / 2 + (this[1] - this[0]) / 2 * sin((p - 0.25f) * 2 * PI.toFloat())
    val at = p * size
    val i = at.toInt()
    val t = at - i
    val a = this[(i + size - 1) % size]
    val b = this[i % size]
    val c = this[(i + 1) % size]
    val d = this[(i + 2) % size]
    return b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)))
}

internal class LiveNum(private var target: Num) {
    val lag = Lag()

    val loops: Boolean get() = target is Num.Loop
    val still: Boolean get() = (target as? Num.Rest)?.value == 0f

    fun rest(time: SceneTime): Float = target.at(time)

    fun now(time: SceneTime): Float = target.at(time) + lag.value

    fun aim(next: Num, time: SceneTime, animate: Boolean) {
        if (next == target) return
        if (animate) lag.add(target.at(time) - next.at(time))
        target = next
    }

    fun spanOpen(time: SceneTime): Boolean = (target as? Num.Span)?.let { time.wallMs < it.endMs } ?: false
}

internal class LiveColor(private var spec: String) {
    private val lags = List(4) { Lag() }
    private var scheme: ColorScheme? = null
    private var target = Color.Unspecified

    val resting: Boolean get() = lags.all { it.resting }

    fun aim(next: String, colors: ColorScheme, animate: Boolean) {
        if (next == spec && scheme === colors) return
        val from = target
        spec = next
        scheme = colors
        target = sceneColor(next, colors)
        if (!animate || from == Color.Unspecified) return
        val a = from.convert(ColorSpaces.Oklab)
        val b = target.convert(ColorSpaces.Oklab)
        lags[0].add(a.red - b.red)
        lags[1].add(a.green - b.green)
        lags[2].add(a.blue - b.blue)
        lags[3].add(a.alpha - b.alpha)
    }

    fun step(dt: Float) = lags.forEach { it.step(dt, Motion.sceneTone, rest = 0.002f) }

    fun now(): Color {
        if (resting) return target
        val b = target.convert(ColorSpaces.Oklab)
        return Color(
            red = (b.red + lags[0].value).coerceIn(0f, 1f),
            green = (b.green + lags[1].value).coerceIn(-0.5f, 0.5f),
            blue = (b.blue + lags[2].value).coerceIn(-0.5f, 0.5f),
            alpha = (b.alpha + lags[3].value).coerceIn(0f, 1f),
            colorSpace = ColorSpaces.Oklab,
        ).convert(ColorSpaces.Srgb)
    }
}

internal class LivePoints(private var target: FloatArray) {
    private var offset = FloatArray(target.size)
    private var velocity = FloatArray(target.size)

    var points = target
        private set
    var version = 0
        private set
    var resting = true
        private set

    fun aim(next: FloatArray, animate: Boolean) {
        if (next.contentEquals(target)) return
        if (animate && next.size == target.size) {
            offset = FloatArray(next.size) { points[it] - next[it] }
            resting = false
        } else {
            offset = FloatArray(next.size)
            velocity = FloatArray(next.size)
            points = next
            resting = true
            version++
        }
        target = next
    }

    fun step(dt: Float, spec: SpringSpec<Float>) {
        if (resting) return
        val friction = 2 * spec.dampingRatio * sqrt(spec.stiffness)
        var left = dt
        while (left > 0f) {
            val h = minOf(left, MAX_STEP)
            for (i in offset.indices) {
                velocity[i] += (-spec.stiffness * offset[i] - friction * velocity[i]) * h
                offset[i] += velocity[i] * h
            }
            left -= h
        }
        resting = offset.indices.all { abs(offset[it]) < POINT_REST && abs(velocity[it]) < POINT_REST * 10 }
        if (resting) {
            offset.fill(0f)
            velocity.fill(0f)
        }
        points = if (resting) target else FloatArray(target.size) { target[it] + offset[it] }
        version++
    }
}

/** `role`, a hue of [hueRole], `role@alpha`, `#rrggbb`, `#aarrggbb`, `mix(a,b,share)` or `light-dark(a,b)`, where a and b are any of these. */
fun sceneColor(spec: String, colors: ColorScheme): Color {
    val text = spec.trim()
    arguments(text, "light-dark", 2)?.let { (light, dark) ->
        return sceneColor(if (colors.surface.luminance() < DARK_LUMINANCE) dark else light, colors)
    }
    arguments(text, "mix", 3)?.let { (a, b, by) ->
        return lerp(sceneColor(a, colors), sceneColor(b, colors), share(by, 1f) ?: 0f)
    }
    arguments(text, "apart", 3)?.let { (color, back, gap) ->
        return apart(sceneColor(color, colors), sceneColor(back, colors), share(gap, 0.6f) ?: 0f)
    }
    val at = text.lastIndexOf('@')
    if (at > 0) return sceneColor(text.take(at), colors).let { it.copy(alpha = it.alpha * (share(text.drop(at + 1), 1f) ?: 1f)) }
    if (text.startsWith("#")) {
        val digits = text.drop(1).toLongOrNull(16) ?: return colors.primary
        return Color(if (text.length <= 7) digits or 0xFF000000 else digits)
    }
    return role(text, colors)
}

private fun share(text: String, max: Float): Float? = text.trim().toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, max)

private fun apart(color: Color, back: Color, gap: Float): Color {
    val own = color.convert(ColorSpaces.Oklab)
    val under = back.convert(ColorSpaces.Oklab).red
    if (abs(own.red - under) >= gap) return color
    val roomier = if (under < 0.5f) under + gap else under - gap
    val kept = if (own.red > under) under + gap else under - gap
    val light = (if (own.red != under && kept in 0f..1f) kept else roomier).coerceIn(0f, 1f)
    var chroma = 1f
    while (true) {
        val moved = Color(light, own.green * chroma, own.blue * chroma, own.alpha, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
        if (chroma <= 0f || abs(moved.convert(ColorSpaces.Oklab).red - light) < GAP_TOLERANCE) return moved
        chroma -= CHROMA_STEP
    }
}

private fun arguments(text: String, name: String, count: Int): List<String>? {
    if (!text.startsWith("$name(") || !text.endsWith(")")) return null
    return splitTop(text.substring(name.length + 1, text.length - 1)).takeIf { it.size == count }
}

private fun splitTop(text: String): List<String> {
    var depth = 0
    val parts = mutableListOf(StringBuilder())
    for (char in text) {
        if (char == '(') depth++
        if (char == ')') depth--
        if (char == ',' && depth == 0) parts += StringBuilder() else parts.last().append(char)
    }
    return parts.map { it.toString() }
}

private val roles: Map<String, ColorScheme.() -> Color> = mapOf(
    "none" to { Color.Transparent },
    "transparent" to { Color.Transparent },
    "onPrimary" to { onPrimary },
    "primaryContainer" to { primaryContainer },
    "onPrimaryContainer" to { onPrimaryContainer },
    "secondary" to { secondary },
    "onSecondary" to { onSecondary },
    "secondaryContainer" to { secondaryContainer },
    "onSecondaryContainer" to { onSecondaryContainer },
    "tertiary" to { tertiary },
    "onTertiary" to { onTertiary },
    "tertiaryContainer" to { tertiaryContainer },
    "onTertiaryContainer" to { onTertiaryContainer },
    "error" to { error },
    "onError" to { onError },
    "errorContainer" to { errorContainer },
    "onErrorContainer" to { onErrorContainer },
    "surface" to { surface },
    "onSurface" to { onSurface },
    "onSurfaceVariant" to { onSurfaceVariant },
    "surfaceContainer" to { surfaceContainer },
    "surfaceContainerHigh" to { surfaceContainerHigh },
    "surfaceContainerHighest" to { surfaceContainerHighest },
    "outline" to { outline },
    "outlineVariant" to { outlineVariant },
    "inverseSurface" to { inverseSurface },
    "inverseOnSurface" to { inverseOnSurface },
    "inversePrimary" to { inversePrimary },
)

private fun role(name: String, colors: ColorScheme): Color = roles[name]?.invoke(colors) ?: hueRole(name, colors) ?: colors.primary
