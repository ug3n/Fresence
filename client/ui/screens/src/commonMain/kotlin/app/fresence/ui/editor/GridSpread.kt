package app.fresence.ui.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.State as ComposeState

private const val SHELLS_ALONE = 1

class GridSpreadPlan(sizes: List<Int>, val lead: Int = 0) {
    private val lengths = sizes.mapIndexed { grid, tiles -> if (grid == 0) maxOf(1, tiles) else SHELLS_ALONE + tiles }
    val total = lead + lengths.sum()

    fun spreads(shown: ComposeState<Int>) = lengths.indices.map { GridSpread(shown, lead + lengths.take(it).sum(), total, first = it == 0) }
}

@Stable
class GridSpread(private val shown: ComposeState<Int>, private val from: Int, private val total: Int, private val first: Boolean = true) {
    val cells: Boolean get() = shown.value >= total || shown.value > from

    val arrivesWhole: Boolean get() = first || shown.value >= total

    fun tiles(index: Int): Boolean = shown.value >= total || shown.value > from + (if (first) 0 else SHELLS_ALONE) + index

    companion object {
        val Done = GridSpread(mutableIntStateOf(0), 0, 0)
    }
}
