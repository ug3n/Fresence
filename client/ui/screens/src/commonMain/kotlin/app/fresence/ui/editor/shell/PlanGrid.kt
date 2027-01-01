package app.fresence.ui.editor.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.DIMMED_ALPHA
import app.fresence.card.tile.RoundedTile
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.BETWEEN_GRIDS
import app.fresence.uikit.attempt
import fresence.content.v1.PlanCell
import fresence.content.v1.SceneDrawing

private val PhraseInset = 8.dp

internal fun planCellTag(cell: String) = "plan-cell-$cell"

private val PlanCell.cols get() = place?.cols ?: 1
private val PlanCell.rows get() = place?.rows ?: 1

private fun PlanCell.top(cell: Dp): Dp {
    val row = place?.row ?: 0
    return if (row == 0) 0.dp else cell + BETWEEN_GRIDS + (cell + TileGap) * (row - 1)
}

/** The planned card where its tiles will stand: the main one drawn, the others said, each to keep or strike out. */
@Composable
internal fun PlanGrid(state: AskState, planned: AskMiddle.Planned) {
    val plan = planned.plan
    val request = planned.request
    val struck = state.struck[request.id].orEmpty()
    val drawing by produceState<SceneDrawing?>(null, plan.program) { value = attempt { state.planDrawing(plan) }.getOrNull() }
    val main = remember(drawing) { drawing?.scene?.let(::sceneOf) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = cellSize(maxWidth)
        Box(Modifier.fillMaxWidth().height(plan.cells.maxOfOrNull { it.top(cell) + span(it.rows, cell) } ?: 0.dp)) {
            for (planCell in plan.cells) {
                key(planCell.id) {
                    val place = Modifier.offset((cell + TileGap) * (planCell.place?.col ?: 0), planCell.top(cell))
                        .size(span(planCell.cols, cell), span(planCell.rows, cell))
                        .testTag(planCellTag(planCell.id))
                        .clip(RoundedTile)
                    val isMain = planCell.id == plan.main
                    if (isMain && main != null) {
                        Box(place.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            SceneTile(main, Modifier.fillMaxSize(), turnable = false)
                        }
                    } else {
                        val out = planCell.id in struck
                        val choice = if (isMain) {
                            Modifier
                        } else {
                            Modifier.toggleable(value = !out, enabled = !request.starting, role = Role.Checkbox) {
                                state.strike(request.id, planCell.id)
                            }
                        }
                        PlanPhrase(planCell, out, place.then(choice))
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlanPhrase(cell: PlanCell, struck: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val ground = if (struck) Modifier.border(1.dp, colors.outlineVariant, RoundedTile) else Modifier.background(colors.surfaceContainerHigh)
    val line = if (struck) TextDecoration.LineThrough else null
    Column(
        modifier.then(ground).padding(PhraseInset).alpha(if (struck) DIMMED_ALPHA else 1f),
        Arrangement.SpaceBetween,
    ) {
        Text(
            cell.phrase,
            Modifier.weight(1f, fill = false),
            color = colors.onSurface,
            style = MaterialTheme.typography.labelMedium,
            textDecoration = line,
            maxLines = if (cell.rows == 1) 2 else 4,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            cell.source,
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            textDecoration = line,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
