package app.fresence.card.scene

import androidx.compose.ui.graphics.vector.PathParser
import app.fresence.model.canvas.MAX_COLOR_CHARS
import app.fresence.model.canvas.Token

private const val MAX_COORDINATE = 2048f
private const val MAX_TURN = 36_000f
private const val MAX_TEXT_CHARS = 80
private const val MAX_PATH_COORDINATE = 4096f
private const val MAX_EPOCH_MS = 100_000_000_000_000L

private val Unbounded = -MAX_COORDINATE..MAX_COORDINATE

private val Ranges = mapOf(
    "alpha" to 0f..1f,
    "trim" to 0f..1f,
    "scale" to -16f..16f,
    "rotate" to -MAX_TURN..MAX_TURN,
    "angle" to -MAX_TURN..MAX_TURN,
    "w" to 0f..1024f,
    "h" to 0f..1024f,
    "size" to 1f..256f,
    "maxW" to 1f..1024f,
    "width" to 0f..256f,
    "width2" to 0f..256f,
    "blend" to 0f..256f,
    "amp" to -256f..256f,
    "wave" to -256f..256f,
    "speed" to -32f..32f,
    "length" to 8f..4096f,
    "delay" to 0f..3000f,
)

internal fun Num.within(key: String): Num {
    val range = Ranges[key] ?: Unbounded
    return when (this) {
        is Num.Rest -> Num.Rest(value.coerceIn(range))
        is Num.Loop -> copy(keys = keys.map { it.coerceIn(range) }, phase = phase % 1f)
        is Num.Span -> Num.Span(from.coerceIn(range), to.coerceIn(range), startMs.coerceIn(0, MAX_EPOCH_MS), endMs.coerceIn(0, MAX_EPOCH_MS))
    }
}

/** Null when the player cannot draw the value of this key. */
internal fun drawableWord(key: String, sent: String): String? = when (key) {
    "text" -> sent.replace(Token) { match -> match.value.takeIf { match.groupValues[2].toLongOrNull() in 0..MAX_EPOCH_MS }.orEmpty() }
        .take(MAX_TEXT_CHARS)
    "d" -> sent.takeIf(::drawablePath)
    "shape" -> sent.takeIf { !it.startsWith("M") || drawablePath(it) }
    "fill", "fill2", "stroke" -> sent.takeIf { it.length <= MAX_COLOR_CHARS }
    else -> sent.take(MAX_TEXT_CHARS)
}

private fun drawablePath(data: String): Boolean = try {
    val bounds = PathParser().parsePathString(data).toPath().getBounds()
    listOf(bounds.left, bounds.top, bounds.right, bounds.bottom).all { it >= -MAX_PATH_COORDINATE && it <= MAX_PATH_COORDINATE }
} catch (_: IllegalArgumentException) {
    false
} catch (_: IndexOutOfBoundsException) {
    false
}
