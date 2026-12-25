package app.fresence.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place

internal data class SheetPicture(val place: Place?, val tileOpen: Boolean, val sheet: SheetLayout, val content: SheetContent, val editing: CardEditing)

@Stable
internal class EditorStage(val sheetState: EditorSheetState) : DragHost {
    var coords by mutableStateOf<LayoutCoordinates?>(null)
    var area by mutableFloatStateOf(0f)
    var galleryPane by mutableStateOf<LayoutCoordinates?>(null)
    val shift = GridShift()
    override val gridFrames = mutableStateMapOf<GridKind, GridFrame>()

    // Not snapshot state: each field is read only while frozen and changes only while not, so a write has nothing to recompose.
    var seen: SheetPicture? = null
        private set
    private var current: SheetPicture? = null
    private var docked = false
    private var rest = SheetHold(null, SheetAnchors(0f, 0f, 0f, 0f), 0f, 0f)

    fun composed(picture: SheetPicture, previewing: Boolean, live: Boolean, docked: Boolean, restsOn: SheetAnchors?) {
        current = picture
        this.docked = docked
        val before = seen
        seen = when {
            before == null || live -> picture
            previewing -> before
            else -> before.copy(place = picture.place, tileOpen = picture.tileOpen)
        }
        if (restsOn == null) return
        val shown = picture.sheet.shown
        rest = SheetHold(sheetState.stop.takeIf { docked && shown }, restsOn, 0f, picture.sheet.pan, shown = shown)
    }

    override fun resting() = SheetHold(rest.stop, sheetState.anchors(rest.anchors), shift.peek, rest.pan, shown = rest.shown)

    override fun sheetTop(): Float? {
        val sheet = current?.sheet?.takeIf { docked && (it.shown || sheetState.carry.shown > 0f) } ?: return null
        return coords?.localToWindow(Offset(0f, area - sheet.height))?.y
    }

    override fun overGallery(at: Offset): Boolean =
        if (docked) sheetTop()?.let { at.y >= it } == true else galleryPane?.takeIf { it.isAttached }?.boundsInWindow()?.contains(at) == true

    override fun holdEnded(held: SheetHold, how: HoldEnd) {
        val carried = held.carry
        if (held.stop != null && carried != null && how != HoldEnd.Restored) sheetState.keepLowered(carried)
    }

    override fun replan(source: DragSource, target: Target, lifted: CarryFlight?): DropPlan? {
        val editing = current?.editing ?: return null
        val (col, row) = target.cell
        return when (source) {
            is DragSource.Placed -> editing.shown.carryPlan(source, target.grid, target.cell)
            is DragSource.Catalog -> lifted?.let { editing.planAt(it.widget, it.shape, target.grid, col, row) }
        }
    }
}

@Composable
internal fun rememberEditorStage(): EditorStage {
    val sheetState = rememberEditorSheetState()
    return remember { EditorStage(sheetState) }
}
