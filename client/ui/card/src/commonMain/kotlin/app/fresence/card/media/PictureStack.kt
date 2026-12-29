package app.fresence.card.media

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.tile.SeriesItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shares of the frame by item id, bottom picture first: what a pick found [drawn] sinks while what the pager points at rises. */
@Stable
internal class PictureStack(
    private val scope: CoroutineScope,
    private val items: () -> List<SeriesItem>,
    private val pages: () -> Int = { items().size },
    private val itemAt: (page: Int) -> SeriesItem? = { items().getOrNull(it) },
    private val position: () -> Float,
) {
    private var under by mutableStateOf(emptyMap<String, Float>())
    private var rise: Job? = null

    var risen by mutableFloatStateOf(1f)
        private set

    var landedAtPick by mutableIntStateOf(0)
        private set

    val fading: Boolean get() = under.isNotEmpty()

    val drawn: Map<String, Float> by derivedStateOf {
        val all = items()
        val pointed = buildMap {
            pagesAt(position(), pages()).forEach { (page, share) -> itemAt(page)?.let { put(it.id, (get(it.id) ?: 0f) + share) } }
        }
        if (fading) blended(under.filterKeys { id -> all.any { it.id == id } }, pointed, risen) else pointed
    }

    fun fade(landed: Int, way: Float, spec: FiniteAnimationSpec<Float> = LandingSpring) {
        if (way <= 0f) return reset()
        val now = drawn
        rise?.cancel()
        under = now
        risen = 0f
        landedAtPick = landed
        rise = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            animate(0f, way, animationSpec = spec) { at, _ -> risen = (at / way).coerceIn(0f, 1f) }
            settle()
        }
    }

    fun reset() {
        rise?.cancel()
        settle()
    }

    private fun settle() {
        under = emptyMap()
        risen = 1f
    }
}

internal fun pagesAt(position: Float, count: Int): Map<Int, Float> {
    if (count == 0) return emptyMap()
    val at = position.coerceIn(0f, (count - 1).toFloat())
    val page = at.toInt()
    val part = at - page
    return if (part == 0f) mapOf(page to 1f) else mapOf(page to 1f - part, page + 1 to part)
}

internal fun blended(under: Map<String, Float>, pointed: Map<String, Float>, risen: Float): Map<String, Float> = buildMap {
    under.forEach { (id, share) -> put(id, share * (1f - risen)) }
    pointed.forEach { (id, share) -> put(id, (get(id) ?: 0f) + share * risen) }
}.filterValues { it > 0f }

/** What [id] is drawn with over the ones before it, the first of them opaque, for each to be seen by its share. */
internal fun Map<String, Float>.alphaOf(id: String): Float {
    val own = this[id] ?: return 0f
    var upToIt = 0f
    for ((other, share) in this) {
        upToIt += share
        if (other == id) break
    }
    return own / upToIt
}
