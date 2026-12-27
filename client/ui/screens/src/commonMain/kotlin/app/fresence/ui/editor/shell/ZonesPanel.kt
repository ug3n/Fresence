package app.fresence.ui.editor.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.ui.editor.GallerySection
import app.fresence.ui.editor.PaneGroupInset
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_tab_tiles
import app.fresence.ui.resources.packs_title
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

internal enum class PanelTab { TILES, SETS }

internal sealed interface PanelView {
    data class Tile(val id: String) : PanelView

    data class Tab(val tab: PanelTab) : PanelView
}

internal fun panelView(selected: String?, tab: PanelTab): PanelView = selected?.let(PanelView::Tile) ?: PanelView.Tab(tab)

/** The tab and group the panel returns to and where each was left; the settings of a tile open at their top. */
@Stable
internal class PanelPlaces {
    var tab by mutableStateOf(PanelTab.TILES)
    var section by mutableStateOf<GallerySection?>(null)
    var setsAsked by mutableStateOf(false)
        private set
    private val lists = mutableMapOf<Pair<PanelTab, GallerySection?>, LazyListState>()

    fun askSets() {
        setsAsked = true
    }

    fun showSets() {
        setsAsked = false
        tab = PanelTab.SETS
    }

    fun list(view: PanelView, section: GallerySection?): LazyListState = when (view) {
        is PanelView.Tile -> LazyListState()
        is PanelView.Tab -> lists.getOrPut(view.tab to section) { LazyListState() }
    }
}

private val TabHeight = 40.dp
private val TabGap = 20.dp

@Composable
internal fun PanelTabs(chosen: PanelTab, withSets: Boolean, onChoose: (PanelTab) -> Unit) = Row(
    Modifier.selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(TabGap),
) {
    val colors = MaterialTheme.colorScheme
    listOfNotNull(PanelTab.TILES, PanelTab.SETS.takeIf { withSets }).forEach { tab ->
        val on = tab == chosen
        val name = stringResource(if (tab == PanelTab.TILES) Res.string.editor_tab_tiles else Res.string.packs_title)
        Box(
            Modifier.heightIn(min = TabHeight).selectable(on, role = Role.Tab, interactionSource = null, indication = null) {
                onChoose(tab)
            },
            Alignment.Center,
        ) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = if (on) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.6f))
        }
    }
}

private val ChipHeight = 40.dp
private val ChipsBelow = 16.dp
private val ChipMinWidth = 48.dp
private val ChipGap = 4.dp
private val ChipPadding = PaddingValues(horizontal = 12.dp)
private val ChipIcon = 18.dp
private val ChipIconGap = 6.dp

@Composable
internal fun SectionSwitch(sections: List<GallerySection>, chosen: GallerySection?, onChoose: (GallerySection) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScrollWithWheel(rememberScrollState()).padding(horizontal = PaneGroupInset).padding(bottom = ChipsBelow),
    horizontalArrangement = Arrangement.spacedBy(ChipGap),
) {
    sections.forEach { section ->
        val checked = section == chosen
        val name = stringResource(section.label)
        ToggleButton(
            checked,
            onCheckedChange = { onChoose(section) },
            modifier = Modifier.widthIn(min = ChipMinWidth).height(ChipHeight).semantics { contentDescription = name },
            colors = ToggleButtonDefaults.tonalToggleButtonColors(),
            contentPadding = ChipPadding,
        ) {
            Symbol(section.icon, size = ChipIcon)
            AnimatedVisibility(
                checked,
                enter = expandHorizontally(Motion.panel(IntSize.VisibilityThreshold), Alignment.Start) + fadeIn(Motion.swapIn),
                exit = shrinkHorizontally(Motion.panel(IntSize.VisibilityThreshold), Alignment.Start) + fadeOut(Motion.swapOut),
            ) {
                Text(name, Modifier.padding(start = ChipIconGap), maxLines = 1, softWrap = false)
            }
        }
    }
}
