package app.fresence.ui.editor.sets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.Agent
import app.fresence.ui.PageLoading
import app.fresence.ui.editor.CardGrids
import app.fresence.ui.editor.CardPreview
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.preview
import app.fresence.ui.factory.PillSwitch
import app.fresence.ui.factory.shrunk
import app.fresence.ui.factory.title
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.packs_title
import app.fresence.ui.resources.sets_tab_own
import app.fresence.ui.resources.sets_tab_ready
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.pageBarColors
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.pageSurface
import app.fresence.uikit.theme.sheetSurface
import org.jetbrains.compose.resources.stringResource

private val WIDE_FROM = 640.dp
private val GRID_MAX_WIDTH = 1040.dp
private val GAP = 12.dp
private val CARD_NATURAL = 320.dp
private val CELL_CORNER = 24.dp
private const val FULL_CARD = 320f / 410f
private const val NARROW_COLUMNS = 2
private const val WIDE_COLUMNS = 4
private const val ROWS_IN_SIGHT = 3

private class SetCell(val key: String, val name: String, val onShow: Boolean, val onPick: () -> Unit, val picture: @Composable () -> Unit)

@Composable
fun SetsPage(state: EditorState, agent: Agent, platform: Platform, onTop: Boolean, onBack: () -> Unit, onOpen: (card: String) -> Unit) {
    val onTopNow by rememberUpdatedState(onTop)
    val sets = remember(state, agent) { SetsState(agent, state) }
    SetsScreen(
        sets,
        platform.builtinSources,
        onBack = { if (onTopNow) onBack() },
        onUse = {
            if (onTopNow) {
                sets.use(it)
                onBack()
            }
        },
        onOpen = { if (onTopNow) onOpen(it) },
    )
}

@Composable
internal fun SetsScreen(
    sets: SetsState,
    sources: List<String>,
    onBack: () -> Unit,
    onUse: (ReadySet) -> Unit,
    onOpen: (card: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cards by sets.cards.collectAsStateWithLifecycle()
    val own = sets.own(cards)
    val tab = sets.tab(own)
    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.pageSurface).pointerInput(Unit) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FresenceTopBar(onBack, maxWidth = Dp.Unspecified, colors = pageBarColors()) { Text(stringResource(Res.string.packs_title)) }
        val labels = listOf(stringResource(Res.string.sets_tab_own), stringResource(Res.string.sets_tab_ready))
        PillSwitch(labels, tab.ordinal, onSelect = { sets.pick(SetsTab.entries[it]) }, modifier = Modifier.padding(bottom = 16.dp))
        val cells = when (tab) {
            SetsTab.OWN -> own.map { ownCell(it, sets, onOpen) }
            SetsTab.READY -> sets.ready().map { readyCell(it, sources, onUse) }
        }
        SetGrid(cells, Modifier.weight(1f))
    }
}

private fun ownCell(set: OwnSet, sets: SetsState, onOpen: (String) -> Unit) = SetCell(set.card.id, set.card.title, set.onShow, { onOpen(set.card.id) }) {
    val drawings by remember(set.card.id) { sets.drawings(set.card.id) }.collectAsStateWithLifecycle(emptyMap())
    CardPreview(set.card, drawings, live = false)
}

@Composable
private fun readyCell(set: ReadySet, sources: List<String>, onUse: (ReadySet) -> Unit) =
    SetCell(set.pack.id, stringResource(set.pack.name), set.onShow, { onUse(set) }) {
        CardGrids(set.pack.preview(sources).card, live = false)
    }

/** The cells in sight are drawn one a frame, and the push holds until the last of them is there. */
@Composable
private fun SetGrid(cells: List<SetCell>, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxWidth(), Alignment.TopCenter) {
    val columns = if (maxWidth >= WIDE_FROM) WIDE_COLUMNS else NARROW_COLUMNS
    val inSight = minOf(cells.size, columns * ROWS_IN_SIGHT)
    val spread = rememberSpreadState(inSight)
    PageLoading(spread.value < inSight)
    val bars = WindowInsets.navigationBars.asPaddingValues()
    LazyVerticalGrid(
        GridCells.Fixed(columns),
        Modifier.widthIn(max = GRID_MAX_WIDTH).fillMaxSize(),
        rememberLazyGridState(),
        PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp + bars.calculateBottomPadding()),
        horizontalArrangement = Arrangement.spacedBy(GAP),
        verticalArrangement = Arrangement.spacedBy(GAP),
    ) {
        itemsIndexed(cells, key = { _, cell -> cell.key }) { at, cell -> SetTile(cell, drawn = at < spread.value || spread.value >= inSight) }
    }
}

@Composable
private fun SetTile(cell: SetCell, drawn: Boolean, modifier: Modifier = Modifier) = Column(modifier) {
    val colors = MaterialTheme.colorScheme
    val frame = RoundedCornerShape(CELL_CORNER)
    val border = if (cell.onShow) Modifier.border(2.dp, colors.primary, frame) else Modifier
    Box(Modifier.fillMaxWidth().clip(frame).background(colors.sheetSurface).then(border)) {
        BoxWithConstraints(Modifier.padding(GAP).fillMaxWidth().aspectRatio(FULL_CARD).clearAndSetSemantics {}, Alignment.TopCenter) {
            if (drawn) Box(Modifier.shrunk(CARD_NATURAL, maxWidth / CARD_NATURAL)) { cell.picture() }
        }
        Box(
            Modifier.matchParentSize().pressable(onClick = cell.onPick).semantics {
                contentDescription = cell.name
                selected = cell.onShow
            },
        )
    }
    Row(Modifier.heightIn(min = 40.dp).padding(start = GAP, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            cell.name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = if (cell.onShow) colors.primary else colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
