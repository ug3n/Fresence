package app.fresence.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import app.fresence.card.geometry.GridKind
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.Layout
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The tile the editor opens with selected, until the screen has brought it into view. */
internal class EditorOpening(private var tile: String? = null) {
    private var selection by mutableStateOf<EditorSelection?>(null)
    val hasSelectedTile: Boolean get() = selection?.selected != null

    fun selectionIn(shown: Layout, onBrowsing: (Boolean) -> Unit): EditorSelection {
        val grid = tile?.let(shown::gridOf)
        return EditorSelection(grid ?: shown.firstGridWithRoom(), tile.takeIf { grid != null }, onBrowsing).also { selection = it }
    }

    /** `grids` are the drawn grids the scroll moves, null where the sheet of the selected tile moves them itself. */
    suspend fun show(shown: Layout, scroll: ScrollState, grids: Map<GridKind, Rect>?, area: () -> Float, density: Density) {
        scroll.scrollTo(0)
        val at = tile?.let(shown::placeOf)
        if (at != null && grids != null) {
            val grid = snapshotFlow { grids[at.first] }.filterNotNull().first()
            val bounds = density.selectionBounds(grid, at.second)
            scroll.scrollBy(scrollToShow(bounds.top, bounds.bottom, area(), with(density) { SheetGap.toPx() }))
        }
        tile = null
    }
}
