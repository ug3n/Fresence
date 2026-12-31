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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.Agent
import app.fresence.model.scene.CustomCard
import app.fresence.protocol.SAVED_CARD_NAME_MAX_CHARS
import app.fresence.ui.PageLoading
import app.fresence.ui.editor.CardGrids
import app.fresence.ui.editor.CardPreview
import app.fresence.ui.editor.EditorState
import app.fresence.ui.editor.preview
import app.fresence.ui.factory.PillSwitch
import app.fresence.ui.factory.ThrowAwayDialog
import app.fresence.ui.factory.shrunk
import app.fresence.ui.factory.title
import app.fresence.ui.platform.Platform
import app.fresence.ui.rememberSpreadState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.account_rename
import app.fresence.ui.resources.action_done
import app.fresence.ui.resources.action_more
import app.fresence.ui.resources.card_kept_name
import app.fresence.ui.resources.factory_card_throw
import app.fresence.ui.resources.packs_title
import app.fresence.ui.resources.sets_ask_change
import app.fresence.ui.resources.sets_none
import app.fresence.ui.resources.sets_tab_own
import app.fresence.ui.resources.sets_tab_ready
import app.fresence.uikit.CancelButton
import app.fresence.uikit.FieldShape
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pageBarColors
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberFocusOnShow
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
private val MENU_SIZE = 40.dp

internal class SetCell(
    val key: String,
    val name: String,
    val onShow: Boolean,
    val onPick: (() -> Unit)?,
    val menu: (@Composable () -> Unit)? = null,
    val picture: @Composable () -> Unit,
)

@Composable
fun SetsPage(state: EditorState, agent: Agent, platform: Platform, onTop: Boolean, onBack: () -> Unit, inField: ((String, Boolean) -> Unit)?) {
    val onTopNow by rememberUpdatedState(onTop)
    val sets = remember(state, agent) { SetsState(agent, state) }
    val keptName = stringResource(Res.string.card_kept_name)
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
        onOpen = { card ->
            when {
                !onTopNow -> Unit

                inField != null -> inField(card, false)

                else -> {
                    sets.useOwn(card, keptName)
                    onBack()
                }
            }
        },
        onAskChange = inField?.let { open -> { card -> if (onTopNow) open(card, true) } },
    )
}

@Composable
internal fun SetsScreen(
    sets: SetsState,
    sources: List<String>,
    onBack: () -> Unit,
    onUse: (ReadySet) -> Unit,
    onOpen: (card: String) -> Unit,
    onAskChange: ((card: String) -> Unit)?,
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
            SetsTab.OWN -> own.map { ownCell(it, sets, onOpen, onAskChange) }
            SetsTab.READY -> sets.ready().map { readyCell(it, sources, onUse) }
        }
        if (cells.isEmpty()) NoSets(Modifier.weight(1f)) else SetGrid(cells, Modifier.weight(1f))
    }
    AskedSetDialog(sets, cards)
}

@Composable
internal fun AskedSetDialog(sets: SetsState, cards: List<CustomCard>) {
    val asked = sets.asked ?: return
    val card = cards.firstOrNull { it.id == asked.card } ?: return
    key(asked) { SetDialog(sets, card, asked) }
}

internal fun ownCell(set: OwnSet, sets: SetsState, onOpen: ((String) -> Unit)?, onAskChange: ((String) -> Unit)?): SetCell {
    val id = set.card.id
    val menu = @Composable {
        SetMenu(onAskChange = onAskChange?.let { { it(id) } }, onRename = { sets.ask(SetAsk.Rename(id)) }, onThrow = { sets.ask(SetAsk.Remove(id)) })
    }
    return SetCell(id, set.card.title, set.onShow, onOpen?.let { { it(id) } }, menu) {
        val drawings by remember(id) { sets.drawings(id) }.collectAsStateWithLifecycle(emptyMap())
        CardPreview(set.card, drawings, live = false)
    }
}

@Composable
private fun NoSets(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(32.dp), Alignment.Center) {
    Text(
        stringResource(Res.string.sets_none),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun readyCell(set: ReadySet, sources: List<String>, onUse: ((ReadySet) -> Unit)?) =
    SetCell(set.pack.id, stringResource(set.pack.name), set.onShow, onUse?.let { { it(set) } }) {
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
internal fun SetTile(cell: SetCell, drawn: Boolean, modifier: Modifier = Modifier) = Column(modifier) {
    val colors = MaterialTheme.colorScheme
    val frame = RoundedCornerShape(CELL_CORNER)
    val border = if (cell.onShow) Modifier.border(2.dp, colors.primary, frame) else Modifier
    Box(Modifier.fillMaxWidth().clip(frame).background(colors.sheetSurface).then(border)) {
        BoxWithConstraints(Modifier.padding(GAP).fillMaxWidth().aspectRatio(FULL_CARD).clearAndSetSemantics {}, Alignment.TopCenter) {
            if (drawn) Box(Modifier.shrunk(CARD_NATURAL, maxWidth / CARD_NATURAL)) { cell.picture() }
        }
        Box(
            Modifier.matchParentSize().then(cell.onPick?.let { Modifier.pressable(onClick = it) } ?: Modifier).semantics {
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
        cell.menu?.invoke()
    }
}

@Composable
private fun SetMenu(onAskChange: (() -> Unit)?, onRename: () -> Unit, onThrow: () -> Unit, modifier: Modifier = Modifier) = Box(modifier) {
    var open by remember { mutableStateOf(false) }
    fun picking(act: () -> Unit) = {
        open = false
        act()
    }
    val more = stringResource(Res.string.action_more)
    Tooltip(more) {
        IconButton(onClick = { open = true }, modifier = Modifier.size(MENU_SIZE), shapes = IconButtonDefaults.shapes()) {
            Symbol("more_vert", size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = more)
        }
    }
    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.large, containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
        if (onAskChange != null) {
            DropdownMenuItem({ Text(stringResource(Res.string.sets_ask_change)) }, picking(onAskChange), leadingIcon = { Symbol("draw") })
        }
        DropdownMenuItem({ Text(stringResource(Res.string.account_rename)) }, picking(onRename), leadingIcon = { Symbol("edit") })
        val danger = MaterialTheme.colorScheme.error
        DropdownMenuItem(
            { Text(stringResource(Res.string.factory_card_throw)) },
            picking(onThrow),
            leadingIcon = { Symbol("delete", tint = danger) },
            colors = MenuDefaults.itemColors(textColor = danger),
        )
    }
}

@Composable
private fun SetDialog(sets: SetsState, card: CustomCard, asked: SetAsk) {
    val runner = LocalRunner.current
    when (asked) {
        is SetAsk.Rename -> RenameDialog(card.title, { name -> runner.run("set_rename", { sets.rename(card.id, name) }) }, sets::dismiss)
        is SetAsk.Remove -> ThrowAwayDialog(card.title, { runner.run("set_remove", { sets.remove(card.id) }) }, sets::dismiss)
    }
}

@Composable
private fun RenameDialog(current: String, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    val ready = name.isNotBlank()
    val rename = { if (ready) onRename(name) }
    FresenceDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.account_rename)) },
        text = {
            OutlinedTextField(
                name,
                onValueChange = { name = it.replace('\n', ' ').take(SAVED_CARD_NAME_MAX_CHARS) },
                modifier = Modifier.fillMaxWidth().focusRequester(rememberFocusOnShow()).testTag("set_name"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { rename() }),
                shape = FieldShape,
            )
        },
        confirmButton = {
            TextButton(onClick = rename, enabled = ready, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.action_done)) }
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}
