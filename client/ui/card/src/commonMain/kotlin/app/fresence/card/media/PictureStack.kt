package app.fresence.card.media

import androidx.compose.animation.core.Animatable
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
import kotlin.math.abs

private const val HAND_HELD = 0.001f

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
    private var ribbon by mutableStateOf(emptyMap<String, Float>())
    private val camera = Animatable(0f)
    private var pitch = 1f
    private var bound = 0

    var risen by mutableFloatStateOf(1f)
        private set

    var landedAtPick by mutableIntStateOf(0)
        private set

    val fading: Boolean get() = under.isNotEmpty() || ribbon.isNotEmpty()

    /** Where each picture of a ride stands, in widths of the frame from the frame itself. */
    val stands: Map<String, Float> by derivedStateOf {
        if (ribbon.isNotEmpty()) return@derivedStateOf riding()
        val count = pages()
        val at = position().coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())
        buildMap { pagesAt(at, count).keys.forEach { page -> itemAt(page)?.let { getOrPut(it.id) { page - at } } } }
    }

    // A hand that takes the pager mid-ride moves the whole ribbon, with the page it pulls in at the end of it.
    private fun riding(): Map<String, Float> {
        val hand = position() - bound
        val at = camera.value / pitch + hand
        val stands = ribbon.mapValuesTo(LinkedHashMap()) { it.value - at }
        if (abs(hand) > HAND_HELD) {
            val side = if (hand > 0f) 1 else -1
            val end = itemAt(bound)?.id?.let(ribbon::get)
            val pulled = itemAt(bound + side)?.id
            if (end != null && pulled != null && pulled !in ribbon) stands[pulled] = end + side - at
        }
        return stands
    }

    val drawn: Map<String, Float> by derivedStateOf {
        val all = items()
        if (ribbon.isNotEmpty()) {
            return@derivedStateOf stands.filter { (id, away) -> abs(away) < 1f && all.any { it.id == id } }.mapValues { 1f - abs(it.value) }
        }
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
        ribbon = emptyMap()
        risen = 0f
        landedAtPick = landed
        rise = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            animate(0f, way, animationSpec = spec) { at, _ -> risen = (at / way).coerceIn(0f, 1f) }
            settle()
        }
    }

    /**
     * Rides from page [from] to page [to]: the picture picked enters from its side and pushes out what is drawn,
     * [pitch] pixels a picture. A pick made on the way bends the same ride, keeping its speed.
     */
    fun slide(landed: Int, from: Int, to: Int, pitch: Float, spec: FiniteAnimationSpec<Float> = LandingSpring) {
        if (pitch <= 0f) return reset()
        val id = itemAt(to)?.id ?: return
        val starts = ribbon.isEmpty()
        if (starts) {
            rise?.cancel()
            this.pitch = pitch
        }
        if (starts || abs(position() - bound) > HAND_HELD) {
            val at = camera.value / this.pitch
            ribbon = stands.mapValues { it.value + at }
            under = emptyMap()
        }
        val slots = ribbon.values
        val slot = ribbon[id] ?: if (to > from) slots.maxOrNull()?.plus(1f) ?: 0f else slots.minOrNull()?.minus(1f) ?: 0f
        ribbon = ribbon + (id to slot)
        bound = to
        val target = slot * this.pitch
        val way = abs(target - camera.value)
        risen = 0f
        landedAtPick = landed
        rise = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            camera.animateTo(target, spec) { risen = if (way > 0f) (1f - abs(target - value) / way).coerceIn(0f, 1f) else 1f }
            settle()
        }
    }

    fun freeze() {
        rise?.cancel()
    }

    fun reset() {
        rise?.cancel()
        settle()
    }

    private fun settle() {
        under = emptyMap()
        ribbon = emptyMap()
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
