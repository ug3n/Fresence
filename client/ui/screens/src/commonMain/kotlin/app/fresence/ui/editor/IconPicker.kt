package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.editor_icon
import app.fresence.ui.resources.editor_icon_all
import app.fresence.ui.resources.editor_icon_empty
import app.fresence.ui.resources.editor_icon_none
import app.fresence.ui.resources.editor_icon_popular
import app.fresence.ui.resources.editor_icon_search
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberFocusOnShow
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val CellSize = 52.dp

internal const val NO_ICON_SYMBOL = "block"

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun IconPicker(selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    PressSurface(
        onClick = { open = true },
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.editor_icon), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Surface(
                shape = CircleShape,
                color = if (selected != null) colors.primaryContainer else colors.surfaceContainerHighest,
                contentColor = if (selected != null) colors.onPrimaryContainer else colors.onSurfaceVariant,
                modifier = Modifier.size(CellSize),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Symbol(selected ?: NO_ICON_SYMBOL, contentDescription = selected?.replace('_', ' ') ?: stringResource(Res.string.editor_icon_none))
                }
            }
            Symbol("chevron_right", tint = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
    if (open) {
        IconSheet(selected, onSelect = {
            onSelect(it)
            open = false
        }, onDismiss = { open = false })
    }
}

@Composable
internal fun IconSheet(selected: String?, onSelect: (String?) -> Unit, onDismiss: () -> Unit) {
    val catalog by produceState(emptyList<CatalogIcon>()) { value = loadIconCatalog() }
    var query by remember { mutableStateOf("") }
    val results = remember(catalog, query) { searchIcons(catalog, query) }
    val popular = remember(catalog) { catalog.filter { it.name in PopularIcons }.sortedBy { PopularIcons.indexOf(it.name) } }
    FresenceSheet(onDismiss, padding = PaddingValues(0.dp), spacing = 0.dp, withKeyboard = true) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(Res.string.editor_icon_search)) },
            leadingIcon = { Symbol("search") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (query.isNotBlank()) results.firstOrNull()?.let { onSelect(it.name) } }),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(rememberFocusOnShow()),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(CellSize),
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (query.isBlank()) {
                item(key = "none") { IconCell(NO_ICON_SYMBOL, selected == null, stringResource(Res.string.editor_icon_none)) { onSelect(null) } }
                sectionHeader(Res.string.editor_icon_popular)
                iconCells("popular", popular, selected, onSelect)
                sectionHeader(Res.string.editor_icon_all)
            } else if (results.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel(stringResource(Res.string.editor_icon_empty)) }
            }
            iconCells("all", results, selected, onSelect)
        }
    }
}

private fun LazyGridScope.sectionHeader(title: StringResource) = item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel(stringResource(title)) }

private fun LazyGridScope.iconCells(section: String, icons: List<CatalogIcon>, selected: String?, onSelect: (String?) -> Unit) =
    items(icons, key = { "$section/${it.name}" }) { icon -> IconCell(icon.name, icon.name == selected, icon.name.replace('_', ' ')) { onSelect(icon.name) } }

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun IconCell(name: String, on: Boolean, description: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    PressSurface(
        onClick = onClick,
        shape = CircleShape,
        color = if (on) colors.primaryContainer else Color.Transparent,
        contentColor = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant,
        modifier = Modifier.size(CellSize),
    ) { Box(contentAlignment = Alignment.Center) { Symbol(name, contentDescription = description) } }
}
