@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.ui

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.theme.Motion

internal const val AT_REST = 0f
internal const val GONE = 1f

// The lowest alpha the renderer still draws: Skia drops a draw whose paint alpha rounds to zero.
internal const val WARM_ALPHA = 1f / 255
private const val PICTURE_FADE = 0.4f

// A leaving page is its empty surface again from this share of the progress it left from: the spring's slow end carries no content.
private const val LEAVE_REVEAL_END = 0.35f
private val FADE_NANOS = Motion.swapOut.durationNanos().toFloat()

// The content of a pushed page: composed from its second moving frame, in once no part of it is loading.
@Stable
internal class PageLoad {
    var body by mutableStateOf(false)
    var composed by mutableStateOf(false)
    var loading by mutableIntStateOf(0)
    private var window by mutableStateOf<RevealWindow?>(null)
    private var last = AT_REST
    val ready: Boolean get() = composed && loading == 0

    // The body was asked for in the last frame, so that frame composed it.
    var mounting = false
        private set

    fun before(progress: Float) {
        mounting = progress > AT_REST && !body
        if (progress > AT_REST) body = true
        if (ready && window == null) window = RevealWindow(progress, AT_REST, leaving = false)
    }

    private var shown by mutableStateOf<Float?>(null)

    val fading: Boolean get() = window?.let { it.leaving && (shown ?: AT_REST) > it.at(last) } == true

    val shownWhole: Boolean get() = window?.let { !it.leaving && shown == GONE } == true

    // A move that turns keeps the reveal it drew last and runs it to the end it turned to.
    fun drawn(progress: Float, gapNanos: Long, animatorScale: Float) {
        val current = window
        if (current != null && progress != last && (progress < last) != current.leaving) {
            window = RevealWindow(last, shown ?: current.at(last), leaving = progress < last)
        }
        last = progress
        val next = window ?: return
        val target = next.at(progress)
        shown = if (next.leaving) leaveFade(shown ?: target, target, gapNanos, animatorScale) else enterFade(shown ?: AT_REST, target, gapNanos, animatorScale)
    }

    fun reveal(progress: Float): Float? = window?.let { shown ?: it.at(progress) }
}

private class RevealWindow(val from: Float, val reveal: Float, val leaving: Boolean) {
    fun at(progress: Float): Float = when {
        leaving -> if (from <= AT_REST) AT_REST else reveal * (progress - from * LEAVE_REVEAL_END) / (from * (GONE - LEAVE_REVEAL_END))
        from >= GONE -> GONE
        else -> reveal + (GONE - reveal) * (progress - from) / (GONE - from)
    }.coerceIn(AT_REST, GONE)
}

private fun leaveFade(from: Float, to: Float, gapNanos: Long, animatorScale: Float): Float {
    if (to >= from || animatorScale <= 0f) return to
    val fade = (from / PICTURE_FADE).coerceAtMost(1f) - gapNanos / animatorScale / FADE_NANOS
    return maxOf(to, fade * PICTURE_FADE)
}

private fun enterFade(from: Float, to: Float, gapNanos: Long, animatorScale: Float): Float {
    if (to <= from || animatorScale <= 0f) return to
    return minOf(to, from + gapNanos / animatorScale / FADE_NANOS)
}

private fun FiniteAnimationSpec<Float>.durationNanos(): Long =
    vectorize(Float.VectorConverter).getDurationNanos(AnimationVector1D(GONE), AnimationVector1D(AT_REST), AnimationVector1D(AT_REST))

/**
 * What a page gives the content drawn on it. [relayouts] counts how many times the pages were laid out anew: a field
 * moved by that loses focus without the user leaving it. A page that left and stays composed is [kept].
 */
internal data class PageContext(val load: PageLoad? = null, val relayouts: () -> Int = { 0 }, val kept: () -> Boolean = { false })

internal val LocalPageContext = compositionLocalOf { PageContext() }

// While loading is true, a pushed page is its empty surface.
@Composable
internal fun PageLoading(loading: Boolean) {
    val load = LocalPageContext.current.load ?: return
    DisposableEffect(load, loading) {
        if (loading) load.loading++
        onDispose { if (loading) load.loading-- }
    }
}
