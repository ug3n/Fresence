package app.fresence.ui.editor.sets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.editor.PaneGroupInset
import app.fresence.ui.factory.AskState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_kept_name
import org.jetbrains.compose.resources.stringResource

private const val PANEL_COLUMNS = 2
private val PanelSetGap = 12.dp

class PanelSets(val state: SetsState, val field: AskState? = null) {
    fun inField(field: AskState?) = PanelSets(state, field)
}

@Composable
internal fun panelSetCells(sets: PanelSets, sources: List<String>, throwAwayOnly: Boolean): List<SetCell> {
    val cards by sets.state.cards.collectAsStateWithLifecycle()
    AskedSetDialog(sets.state, cards)
    val field = sets.field
    val keptName = stringResource(Res.string.card_kept_name)
    val open: (String) -> Unit = { card -> field?.openSet(card, correcting = false) ?: sets.state.useOwn(card, keptName) }
    val askChange: ((String) -> Unit)? = field?.let { asked -> { card -> asked.openSet(card, correcting = true) } }
    val own = sets.state.own(cards).map {
        ownCell(it, sets.state, open.takeUnless { throwAwayOnly }, askChange.takeUnless { throwAwayOnly })
    }
    val use = sets.state::use.takeUnless { throwAwayOnly }
    return own + sets.state.ready().map { readyCell(it, sources, use) }
}

internal fun LazyListScope.setRows(cells: List<SetCell>) = items(cells.chunked(PANEL_COLUMNS), key = { it.first().key }) { row ->
    Row(Modifier.fillMaxWidth().padding(horizontal = PaneGroupInset), Arrangement.spacedBy(PanelSetGap)) {
        row.forEach { SetTile(it, drawn = true, Modifier.weight(1f)) }
        repeat(PANEL_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
    }
}
