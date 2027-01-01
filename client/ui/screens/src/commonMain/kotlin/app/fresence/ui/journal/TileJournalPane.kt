package app.fresence.ui.journal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.ui.editor.PaneFace
import app.fresence.ui.editor.PaneRows
import app.fresence.ui.factory.TileJournalState
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.platform.FileSaver
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_journal
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

@Composable
internal fun journalFace(state: TileJournalState, clock: Clock, saver: FileSaver?, onClose: () -> Unit): PaneFace {
    val list = remember(state) { LazyListState() }
    val today = state.today(clock)
    KeepsAboveTheForm(state.form?.entry?.key, list)
    return PaneFace(
        stringResource(Res.string.tile_journal),
        state,
        list,
        onClose,
        PaneRows(EntryGap, JournalPadding) { journalRows(state, today) },
        actions = { ExportAction(state, saver) },
        over = {
            JournalActions(state, Modifier.align(Alignment.BottomCenter)) {
                AnimatedVisibility(state.spec != null && state.form == null, enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
                    AddEntry(state::add)
                }
            }
        },
        foot = { FormUnderTheList(state) },
    )
}

@Composable
private fun FormUnderTheList(state: TileJournalState) {
    val form = state.form
    AnimatedVisibility(
        form != null,
        enter = expandVertically(Motion.panel(IntSize.VisibilityThreshold), Alignment.Top) + fadeIn(Motion.swapIn),
        exit = shrinkVertically(Motion.shrinkAfterSwapOut, Alignment.Top) + fadeOut(Motion.swapOut),
    ) {
        val drawn = lastWhile(form, form != null) ?: return@AnimatedVisibility
        val spec = state.spec ?: return@AnimatedVisibility
        EntryForm(drawn, spec, state, Modifier.padding(16.dp))
    }
}

@Composable
private fun KeepsAboveTheForm(chosen: String?, list: LazyListState) = LaunchedEffect(chosen, list) {
    if (chosen == null) return@LaunchedEffect
    snapshotFlow { list.layoutInfo.viewportEndOffset }.collect { end ->
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == chosen } ?: return@collect
        val hidden = row.offset + row.size - end
        if (hidden > 0) list.scrollBy(hidden.toFloat())
    }
}
