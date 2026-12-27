package app.fresence.ui.editor

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.dashedOutline
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.shownShape
import app.fresence.card.tile.visibility
import app.fresence.card.tile.visibleTiles
import app.fresence.model.PersonCardView
import app.fresence.model.WidgetView
import app.fresence.ui.offer.ProblemFace
import app.fresence.ui.offer.TicketProblem
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.invite_offline
import app.fresence.ui.resources.invite_offline_hint
import app.fresence.ui.resources.join_not_now
import app.fresence.ui.resources.pack_link_broken
import app.fresence.ui.resources.pack_link_newer
import app.fresence.ui.resources.pack_preview_gone
import app.fresence.ui.resources.pack_preview_replaces
import app.fresence.ui.resources.pack_preview_replaces_examples
import app.fresence.ui.resources.pack_preview_title
import app.fresence.ui.resources.pack_preview_use
import app.fresence.ui.resources.pack_title_failed
import app.fresence.ui.resources.pack_title_gone
import app.fresence.ui.resources.pack_title_newer
import app.fresence.uikit.Button
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.resources.limit_saved_cards
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.lightEdge
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val ActionHeight = 56.dp
private val CardShape = RoundedCornerShape(28.dp)
private val CardPadding = 12.dp
private val PlateMaxHeight = 360.dp
private val PendingPlateHeight = 240.dp
private val SectionGap = 16.dp
private val retryable = setOf(PackProblem.Offline, PackProblem.Failed)

// The host closes the sheet once ui.applied is set.
@Composable
fun PackPreviewSheet(state: PackPreviewState, onDismiss: () -> Unit, modifier: Modifier = Modifier, layout: LayoutClass = LayoutClass.PHONE) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    PackPreviewContent(ui, PackPreviewEvents(state::use, state::retry, onDismiss), modifier, layout)
}

class PackPreviewEvents(val onUse: () -> Unit, val onRetry: () -> Unit, val onDismiss: () -> Unit)

@Composable
fun PackPreviewContent(ui: PackPreviewUiState, events: PackPreviewEvents, modifier: Modifier = Modifier, layout: LayoutClass = LayoutClass.PHONE) {
    val onDismiss = events.onDismiss
    FresenceSheet(onDismiss, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp), modifier = modifier, dialog = layout == LayoutClass.DESKTOP) {
        Text(
            if (ui.name.isEmpty()) stringResource(Res.string.pack_preview_title) else ui.name,
            style = MaterialTheme.typography.headlineSmall,
        )
        val problem = ui.problem
        if (ui.card != null) {
            Text(
                stringResource(if (ui.examples.isNotEmpty()) Res.string.pack_preview_replaces_examples else Res.string.pack_preview_replaces),
                style = MaterialTheme.typography.bodyLarge,
            )
            PackCardPlate(ui.card, ui.examples)
            if (problem != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Symbol("error", size = 20.dp, tint = MaterialTheme.colorScheme.error)
                    Text(problemText(problem), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            val face = problem?.let { problemFace(it, if (it in retryable) events.onRetry else null) }
            Surface(
                Modifier.fillMaxWidth().height(PendingPlateHeight),
                shape = CardShape,
                color = MaterialTheme.colorScheme.cardSurface,
                border = MaterialTheme.colorScheme.lightEdge(),
            ) {
                Crossfade(face, animationSpec = Motion.crossfade()) { shown ->
                    Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                        if (shown != null) {
                            ProblemFace(shown, ink = MaterialTheme.colorScheme.onSurface, onInk = MaterialTheme.colorScheme.surface)
                        } else {
                            LoadingIndicator(Modifier.size(48.dp))
                        }
                    }
                }
            }
        }
        if (ui.canUse) {
            Button(
                onClick = events.onUse,
                enabled = !ui.applying,
                modifier = Modifier.fillMaxWidth().height(ActionHeight).focusRequester(rememberFocusOnShow()),
                shapes = ButtonDefaults.shapes(),
            ) {
                if (ui.applying) LoadingIndicator(Modifier.size(24.dp)) else Text(stringResource(Res.string.pack_preview_use))
            }
        }
        if (ui.canUse) {
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = ActionHeight), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.join_not_now))
            }
        }
    }
}

@Composable
private fun PackCardPlate(card: PersonCardView, examples: Set<Widget>) {
    Surface(
        Modifier.fillMaxWidth().heightIn(max = PlateMaxHeight),
        shape = CardShape,
        color = MaterialTheme.colorScheme.cardSurface,
        border = MaterialTheme.colorScheme.lightEdge(),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(CardPadding), Arrangement.spacedBy(SectionGap)) {
            if (card.row.isNotEmpty()) PackGrid(card.row, GridKind.ROW, examples)
            if (card.detail.isNotEmpty()) PackGrid(card.detail, GridKind.DETAIL, examples)
        }
    }
}

private val PreviewVisibility = { _: Int, view: WidgetView -> if (view.visibility() == Visibility.HIDDEN) Visibility.DIMMED else Visibility.SHOWN }

@Composable
private fun PackGrid(views: List<WidgetView>, kind: GridKind, examples: Set<Widget>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = cellSize(maxWidth)
        CardGrid(views, kind, photoFile = null, clipFile = null, live = false, warmUp = false, visibility = PreviewVisibility)
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        views.visibleTiles(kind, visibility = PreviewVisibility).filter { it.widget in examples }.forEach { tile ->
            val place = tile.widget.gridPlace
            Spacer(
                Modifier.offset(x = (cell + TileGap) * place.col, y = (cell + TileGap) * place.row)
                    .size(span(place.cols, cell), span(place.rows, cell))
                    .dashedOutline(tile.widget.shownShape, color),
            )
        }
    }
}

@Composable
private fun problemText(problem: PackProblem): String = stringResource(
    when (problem) {
        PackProblem.InvalidLink -> Res.string.pack_link_broken
        PackProblem.NotFound -> Res.string.pack_preview_gone
        PackProblem.Offline -> KitRes.string.error_unreachable
        PackProblem.UpdateNeeded -> Res.string.pack_link_newer
        PackProblem.SetsFull -> KitRes.string.limit_saved_cards
        PackProblem.Failed -> KitRes.string.error_failed
    },
)

@Composable
private fun problemFace(problem: PackProblem, onRetry: (() -> Unit)?): TicketProblem = when (problem) {
    PackProblem.InvalidLink -> TicketProblem(stringResource(Res.string.pack_link_broken), null, onRetry, icon = "link_off")
    PackProblem.NotFound -> TicketProblem(stringResource(Res.string.pack_title_gone), stringResource(Res.string.pack_preview_gone), onRetry, "search_off")
    PackProblem.Offline -> TicketProblem(stringResource(Res.string.invite_offline), stringResource(Res.string.invite_offline_hint), onRetry)
    PackProblem.UpdateNeeded -> TicketProblem(stringResource(Res.string.pack_title_newer), stringResource(Res.string.pack_link_newer), onRetry, "system_update")
    PackProblem.SetsFull -> TicketProblem(problemText(problem), null, onRetry, icon = "error")
    PackProblem.Failed -> TicketProblem(stringResource(Res.string.pack_title_failed), null, onRetry, icon = "error")
}
