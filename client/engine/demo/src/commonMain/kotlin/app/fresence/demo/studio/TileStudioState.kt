package app.fresence.demo.studio

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.cols
import app.fresence.card.tile.kind
import app.fresence.card.tile.rows
import app.fresence.card.tile.source
import app.fresence.card.tile.wire
import app.fresence.demo.SwapKind
import app.fresence.demo.TileSwapFixtures
import app.fresence.model.WidgetView
import app.fresence.ui.editor.preferredSizes
import app.fresence.ui.onboarding.sample.SampleImages
import app.fresence.ui.viewmodel.UiViewModel
import fresence.content.v1.OnMissing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Instant
import fresence.content.v1.Place as WirePlace

enum class StudioLook(val wire: String) { SYSTEM("system"), LIGHT("light"), DARK("dark") }

val StudioHolds = listOf(0, 500, 1000, 2000)
const val STUDIO_HOLD_MAX_MS = 4000
private const val DEFAULT_HOLD_MS = 500
val StudioFontScales = listOf(1f, 1.3f, 2f)

private const val CHAIN_SEPARATOR = '>'
private const val MIN_CHAIN = 2

// at is the fraction of the move from chain[step] to chain[step + 1]; hold is how long play rests on each state before the next move.
data class StudioPick(
    val kind: String,
    val chain: List<String>,
    val step: Int = 0,
    val at: Float = 0f,
    val look: StudioLook = StudioLook.SYSTEM,
    val font: Float = 1f,
    val hold: Int = DEFAULT_HOLD_MS,
) {
    val steps: Int get() = chain.size - 1
    val progress: Float get() = (step + at) / steps
    val from: String get() = chain[step]
    val to: String get() = chain[step + 1]

    fun line(): String = listOf(
        "kind" to kind,
        "chain" to chain.joinToString(CHAIN_SEPARATOR.toString()),
        "step" to step.toString(),
        "at" to ((at * PERCENT).toInt() / PERCENT.toFloat()).toString(),
        "look" to look.wire,
        "font" to font.toString(),
        "hold" to hold.toString(),
    ).joinToString(",") { "${it.first}=${it.second}" }

    fun at(progress: Float): StudioPick {
        val scaled = progress.coerceIn(0f, 1f) * steps
        val step = scaled.toInt().coerceAtMost(steps - 1)
        return copy(step = step, at = scaled - step)
    }

    companion object {
        fun parse(line: String): StudioPick? {
            val parts = line.split(',').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val chain = parts["chain"]?.split(CHAIN_SEPARATOR)?.takeIf { it.size >= MIN_CHAIN } ?: return null
            return StudioPick(
                kind = parts["kind"] ?: return null,
                chain = chain,
                step = parts["step"]?.toIntOrNull()?.coerceIn(0, chain.size - MIN_CHAIN) ?: 0,
                at = parts["at"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f,
                look = StudioLook.entries.firstOrNull { it.wire == parts["look"] } ?: StudioLook.SYSTEM,
                font = parts["font"]?.toFloatOrNull() ?: 1f,
                hold = parts["hold"]?.toIntOrNull()?.coerceIn(0, STUDIO_HOLD_MAX_MS) ?: DEFAULT_HOLD_MS,
            )
        }
    }
}

private const val PERCENT = 100

// The move length is measured while the chain plays and grows when a later move runs longer, so play keeps its place and only ever goes forward.
data class StudioPlayhead(val step: Int, val at: Float, val steps: Int, val resting: Long = 0L) {
    val done: Boolean get() = step == steps - 1 && at >= 1f
    val progress: Float get() = (step + at) / steps

    fun advance(nanos: Long, move: Long, hold: Long): StudioPlayhead {
        var head = this
        var left = nanos
        while (left > 0 && !head.done) {
            if (head.resting > 0) {
                val rest = minOf(head.resting, left)
                head = head.copy(resting = head.resting - rest)
                left -= rest
                continue
            }
            val ahead = ((1f - head.at) * move).toLong()
            head = when {
                left < ahead -> head.copy(at = head.at + left.toFloat() / move)
                head.step == steps - 1 -> head.copy(at = 1f)
                else -> head.copy(step = head.step + 1, at = 0f, resting = hold)
            }
            left -= minOf(left, ahead)
        }
        return head
    }
}

// One real card holds as many sizes of the kind as its detail grid fits; from and to are its tiles at both ends of the move.
data class StudioCard(val sizes: List<GridSize>, val from: List<WidgetView>, val to: List<WidgetView>)

// take counts the fresh starts: each one is a new set of cards that draws from and then moves to to.
data class TileStudioUiState(
    val pick: StudioPick,
    val kinds: List<String>,
    val states: List<String>,
    val cards: List<StudioCard>,
    val playing: Boolean,
    val take: Int,
) {
    val line: String get() = pick.line()
}

interface TileStudioEvents {
    fun kind(name: String)
    fun insert(index: Int, state: String)
    fun move(from: Int, to: Int)
    fun remove(index: Int)
    fun seek(progress: Float)
    fun moved(progress: Float)
    fun play()
    fun played()
    fun look(look: StudioLook)
    fun font(scale: Float)
    fun hold(ms: Int)
}

class TileStudioState(start: StudioPick? = null, now: Instant = Clock.System.now()) :
    UiViewModel(),
    TileStudioEvents {
    private val kinds = TileSwapFixtures.kinds(now, SampleImages.albumArt.uri)
    private val state = MutableStateFlow(valid(start).let { project(it ?: firstPick(kinds.first()), playing = it == null, take = 0) })
    val uiState: StateFlow<TileStudioUiState> = state.asStateFlow()

    private fun valid(pick: StudioPick?): StudioPick? {
        val kind = kinds.firstOrNull { it.name == pick?.kind } ?: return null
        val names = kind.states.map { it.name }
        return pick?.takeIf { it.chain.all { name -> name in names } }
    }

    private fun kindOf(pick: StudioPick): SwapKind = kinds.first { it.name == pick.kind }

    private fun project(pick: StudioPick, playing: Boolean, take: Int): TileStudioUiState {
        val kind = kindOf(pick)
        val base = kind.states.first().view.widget
        val sizes = (preferredSizes(base.kind, base.forms.firstOrNull(), base.source) + GridSize(base.cols, base.rows)).distinct()
        val from = kind.state(pick.from).view
        val to = kind.state(pick.to).view
        return TileStudioUiState(
            pick = pick,
            kinds = kinds.map { it.name },
            states = kind.states.map { it.name },
            cards = packed(sizes).map { places -> StudioCard(places.map { it.size }, places.map(from::shownAt), places.map(to::shownAt)) },
            playing = playing,
            take = take,
        )
    }

    private fun restart(change: (StudioPick) -> StudioPick) = state.update {
        project(change(it.pick).copy(step = 0, at = 0f), playing = true, take = it.take + 1)
    }

    private fun keep(change: (StudioPick) -> StudioPick) = state.update { project(change(it.pick), it.playing, it.take) }

    // A step forward goes on from the target the cards already hold; any other jump starts fresh cards at the new from.
    private fun moveTo(progress: Float, playing: (TileStudioUiState) -> Boolean) = state.update {
        val next = it.pick.at(progress)
        val take = if (next.step == it.pick.step || next.step == it.pick.step + 1) it.take else it.take + 1
        project(next, playing(it), take)
    }

    override fun kind(name: String) {
        val kind = kinds.firstOrNull { it.name == name } ?: return
        restart { firstPick(kind).copy(look = it.look, font = it.font, hold = it.hold) }
    }

    override fun insert(index: Int, state: String) {
        val chain = this.state.value.pick.chain
        if (state !in this.state.value.states || index !in 0..chain.size) return
        rechain(chain.toMutableList().apply { add(index, state) })
    }

    // to is a slot of the chain as it stands, 0 before the first state and size after the last.
    override fun move(from: Int, to: Int) {
        val chain = state.value.pick.chain
        if (from !in chain.indices || to !in 0..chain.size) return
        val moved = chain.toMutableList()
        val name = moved.removeAt(from)
        moved.add(if (to > from) to - 1 else to, name)
        rechain(moved)
    }

    override fun remove(index: Int) {
        val chain = state.value.pick.chain
        if (index !in chain.indices) return
        rechain(chain.filterIndexed { i, _ -> i != index })
    }

    private fun rechain(chain: List<String>) {
        val next = chain.withoutRepeats()
        if (next.size < MIN_CHAIN || next == state.value.pick.chain) return
        restart { it.copy(chain = next) }
    }

    override fun seek(progress: Float) = moveTo(progress) { false }

    override fun moved(progress: Float) = moveTo(progress) { it.playing }

    override fun play() = when {
        state.value.playing -> state.update { it.copy(playing = false) }
        state.value.pick.progress < 1f -> state.update { it.copy(playing = true) }
        else -> restart { it }
    }

    override fun played() = state.update { project(it.pick.at(1f), playing = false, take = it.take) }

    override fun look(look: StudioLook) = keep { it.copy(look = look) }

    override fun font(scale: Float) = keep { it.copy(font = scale) }

    override fun hold(ms: Int) = keep { it.copy(hold = ms.coerceIn(0, STUDIO_HOLD_MAX_MS)) }
}

private fun firstPick(kind: SwapKind) = StudioPick(kind.name, kind.states.map { it.name })

private fun List<String>.withoutRepeats(): List<String> = filterIndexed { i, name -> i == 0 || this[i - 1] != name }

// Largest first, each into the first card with room, the way a person fills the grid.
internal fun packed(sizes: List<GridSize>): List<List<Place>> {
    val cards = mutableListOf<MutableList<Place>>()
    sizes.sortedWith(compareByDescending<GridSize> { it.rows }.thenByDescending { it.cols }).forEach { size ->
        val spot = cards.firstNotNullOfOrNull { card -> card.firstFree(size)?.let { card to it } }
        if (spot != null) {
            spot.first += spot.second
        } else {
            cards += mutableListOf(Place(col = 0, cols = size.cols, row = 0, rows = size.rows))
        }
    }
    return cards
}

private fun List<Place>.firstFree(size: GridSize): Place? = (0..GridKind.DETAIL.rows - size.rows).firstNotNullOfOrNull { row ->
    (0..GRID_COLUMNS - size.cols).map { col -> Place(col = col, cols = size.cols, row = row, rows = size.rows) }
        .firstOrNull { place -> place.fitsIn(GridKind.DETAIL) && none(place::overlaps) }
}

// A real card hides an empty tile; the studio dims it instead, the look a tile set to dim when empty has.
private fun WidgetView.shownAt(place: Place) = copy(
    widget = widget.copy(
        id = "${widget.id}-${place.cols}x${place.rows}",
        place = WirePlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows),
        on_missing = OnMissing.ON_MISSING_DIM,
    ),
)
