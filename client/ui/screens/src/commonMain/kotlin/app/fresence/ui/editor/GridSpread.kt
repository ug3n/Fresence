package app.fresence.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State as ComposeState

internal const val TILES_PER_FRAME = 2

class GridSpreadPlan(sizes: List<Int>, val lead: Int = 0) {
    private val lengths = sizes.map { maxOf(1, (it + TILES_PER_FRAME - 1) / TILES_PER_FRAME) }
    val total = lead + lengths.sum()

    fun spreads(shown: ComposeState<Int>) = lengths.indices.map { GridSpread(shown, lead + lengths.take(it).sum(), total, first = it == 0) }
}

@Stable
class GridSpread(private val shown: ComposeState<Int>, private val from: Int, private val total: Int, private val first: Boolean = true) {
    val cells: Boolean get() = shown.value >= total || shown.value > from

    val arrivesWhole: Boolean get() = first || shown.value >= total

    fun tiles(index: Int): Boolean = shown.value >= total || shown.value > from + index / TILES_PER_FRAME

    companion object {
        val Done = GridSpread(mutableIntStateOf(0), 0, 0)
    }
}
