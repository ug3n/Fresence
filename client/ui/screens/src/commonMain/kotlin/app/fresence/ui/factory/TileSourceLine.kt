package app.fresence.ui.factory

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.ValueShape
import app.fresence.card.tile.deviceKindName
import app.fresence.card.tile.sourceName
import app.fresence.card.tile.sourceSymbol
import app.fresence.model.scene.TileSourceState
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_source_exit
import app.fresence.ui.resources.tile_source_failed
import app.fresence.ui.resources.tile_source_failed_since
import app.fresence.ui.resources.tile_source_status
import app.fresence.ui.resources.tile_source_timeout
import app.fresence.ui.resources.tile_source_too_large
import app.fresence.ui.resources.tile_source_unknown
import app.fresence.ui.resources.tile_source_unreachable
import app.fresence.ui.resources.tile_source_unreadable
import app.fresence.ui.resources.tile_sources
import app.fresence.uikit.Disclosed
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import fresence.content.v1.DeviceKind
import fresence.content.v1.InputProblem
import org.jetbrains.compose.resources.stringResource

internal fun lineSource(sources: List<TileSourceState>): TileSourceState? = sources.firstOrNull { it.failure != null }
    ?: sources.filter { it.at != null }.minByOrNull { checkNotNull(it.at) }
    ?: sources.firstOrNull()

@Composable
internal fun TileSourceBanner(sources: List<TileSourceState>, modifier: Modifier = Modifier) {
    Disclosed(lineSource(sources)?.takeIf { it.failure != null }) { failed ->
        Listing(sources, modifier) { open, toggle -> FailureBanner(failed, open, toggle) }
    }
}

@Composable
internal fun TileSourceLine(sources: List<TileSourceState>, modifier: Modifier = Modifier) {
    Disclosed(lineSource(sources)?.takeIf { it.failure == null }) { oldest ->
        Listing(sources, modifier) { open, toggle -> QuietLine(oldest, open, toggle) }
    }
}

@Composable
private fun Listing(sources: List<TileSourceState>, modifier: Modifier = Modifier, head: @Composable (open: Boolean, toggle: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        head(open) { open = !open }
        Disclosed(sources.takeIf { open }) { SourceList(it, Modifier.padding(top = 8.dp)) }
    }
}

@Composable
private fun FailureBanner(source: TileSourceState, open: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val problem = problemText(source).orEmpty()
    val name = nameOf(source)
    val at = source.at
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.errorContainer)
            .pressable(onClick = toggle)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Symbol("sync_problem", size = 24.dp, tint = colors.onErrorContainer)
        Text(
            if (at == null) {
                stringResource(Res.string.tile_source_failed, problem, name)
            } else {
                stringResource(Res.string.tile_source_failed_since, problem, name, agoText(at))
            },
            Modifier.weight(1f),
            color = colors.onErrorContainer,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Chevron(open, colors.onErrorContainer)
    }
}

@Composable
private fun QuietLine(source: TileSourceState, open: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val said = source.at?.let { listOfNotNull(readerOf(source), agoText(it)).joinToString(", ") }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).pressable(onClick = toggle).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        Symbol("sync", size = 18.dp, tint = colors.onSurfaceVariant)
        Text(
            said ?: nameOf(source),
            Modifier.weight(1f),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Chevron(open, colors.onSurfaceVariant)
    }
}

@Composable
private fun Chevron(open: Boolean, tint: Color) {
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.disclose(), label = "tile_sources")
    Symbol("expand_more", Modifier.graphicsLayer { rotationZ = turn }, 20.dp, tint, stringResource(Res.string.tile_sources))
}

@Composable
internal fun SourceList(sources: List<TileSourceState>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, Arrangement.spacedBy(2.dp)) {
        sources.forEachIndexed { index, source ->
            val top = if (index == 0) 16.dp else 4.dp
            val bottom = if (index == sources.lastIndex) 16.dp else 4.dp
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(top, top, bottom, bottom))
                    .background(colors.surfaceContainerHigh)
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                val icon = source.reading?.let { sourceSymbol(it, ValueShape.TEXT) } ?: if (source.line) "terminal" else "language"
                Symbol(icon, size = 24.dp, tint = colors.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(nameOf(source), style = MaterialTheme.typography.bodyLarge)
                    val problem = problemText(source)
                    (problem ?: readerOf(source))?.let {
                        Text(it, color = if (problem != null) colors.error else colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                source.at?.let { Text(agoText(it), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun nameOf(source: TileSourceState): String = source.name.ifEmpty { source.reading?.let { sourceName(it) }.orEmpty() }

@Composable
private fun readerOf(source: TileSourceState): String? {
    val accessory = source.accessory?.ifBlank { deviceKindName(DeviceKind.DEVICE_KIND_UNSPECIFIED) }
    val device = source.device?.let { it.name.ifBlank { deviceKindName(it.kind) } }
    return listOfNotNull(accessory, device).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun problemText(source: TileSourceState): String? {
    val failure = source.failure ?: return null
    return when (failure.problem) {
        InputProblem.INPUT_PROBLEM_STATUS ->
            stringResource(if (source.line) Res.string.tile_source_exit else Res.string.tile_source_status, failure.status)

        InputProblem.INPUT_PROBLEM_UNREACHABLE -> stringResource(Res.string.tile_source_unreachable)
        InputProblem.INPUT_PROBLEM_TIMEOUT -> stringResource(Res.string.tile_source_timeout)
        InputProblem.INPUT_PROBLEM_UNREADABLE -> stringResource(Res.string.tile_source_unreadable)
        InputProblem.INPUT_PROBLEM_TOO_LARGE -> stringResource(Res.string.tile_source_too_large)
        else -> stringResource(Res.string.tile_source_unknown)
    }
}
