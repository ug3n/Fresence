package app.fresence.ui.editor.shell

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.TileGap
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.scene.SceneTile
import app.fresence.card.scene.sceneOf
import app.fresence.card.tile.RoundedTile
import app.fresence.card.tile.dashedOutline
import app.fresence.ui.factory.AskMiddle
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.BETWEEN_GRIDS
import app.fresence.uikit.Symbol
import app.fresence.uikit.attempt
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.theme.Motion
import fresence.content.v1.PlanAct
import fresence.content.v1.PlanCell
import fresence.content.v1.SceneDrawing
import fresence.content.v1.TileShape

internal fun planCellTag(cell: String) = "plan-cell-$cell"

private val PlanCell.cols get() = place?.cols ?: 1
private val PlanCell.rows get() = place?.rows ?: 1

private fun PlanCell.top(cell: Dp): Dp {
    val row = place?.row ?: 0
    return if (row == 0) 0.dp else cell + BETWEEN_GRIDS + (cell + TileGap) * (row - 1)
}

private fun PlanCell.stub() = Stub(phrase, shows, icon, act, source)

private fun swap(): ContentTransform = fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)

/** The planned card where its tiles will stand: the main one drawn, the others sketched, each to keep or take out. */
@Composable
internal fun PlanGrid(state: AskState, planned: AskMiddle.Planned) {
    val plan = planned.plan
    val request = planned.request
    val struck = state.struck[request.id].orEmpty()
    val drawing by produceState<SceneDrawing?>(null, plan.program) { value = attempt { state.planDrawing(plan) }.getOrNull() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = cellSize(maxWidth)
        Box(Modifier.fillMaxWidth().height(plan.cells.maxOfOrNull { it.top(cell) + span(it.rows, cell) } ?: 0.dp)) {
            for (planCell in plan.cells) {
                key(planCell.id) {
                    val place = Modifier.offset((cell + TileGap) * (planCell.place?.col ?: 0), planCell.top(cell))
                        .size(span(planCell.cols, cell), span(planCell.rows, cell))
                        .testTag(planCellTag(planCell.id))
                        .clip(RoundedTile)
                    if (planCell.id == plan.main) {
                        MainCell(planCell, drawing, place)
                    } else {
                        val out = planCell.id in struck
                        val choice = Modifier.toggleable(value = !out, enabled = !request.starting, role = Role.Checkbox) {
                            state.strike(request.id, planCell.id)
                        }
                        ChosenCell(planCell, out, place.then(choice))
                    }
                }
            }
        }
    }
}

@Composable
private fun MainCell(cell: PlanCell, drawing: SceneDrawing?, modifier: Modifier = Modifier) {
    val scene = remember(drawing) { drawing?.scene?.let(::sceneOf) }
    val stub = remember(cell) { cell.stub() }
    KeyedContent(scene, { it != null }, { swap() }, "plan-main", modifier) { drawn ->
        if (drawn == null) {
            StubTile(stub, cell.cols, cell.rows, Modifier.fillMaxSize())
        } else {
            Hinted(stub.source, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().semantics { contentDescription = stub.spoken }.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    SceneTile(drawn, Modifier.fillMaxSize(), turnable = false)
                    cell.act?.let { ActChip(it, small = cell.cols == 1 && cell.rows == 1, Modifier.align(Alignment.BottomEnd)) }
                }
            }
        }
    }
}

@Composable
private fun ChosenCell(cell: PlanCell, out: Boolean, modifier: Modifier = Modifier) {
    val stub = remember(cell) { cell.stub() }
    KeyedContent(out, { it }, { swap() }, "plan-cell", modifier) { gone ->
        if (gone) TakenOut(stub, Modifier.fillMaxSize()) else StubTile(stub, cell.cols, cell.rows, Modifier.fillMaxSize())
    }
}

@Composable
private fun TakenOut(stub: Stub, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Hinted(stub.hint, modifier) {
        Box(
            Modifier.fillMaxSize()
                .semantics { contentDescription = stub.spoken }
                .dashedOutline(TileShape.TILE_SHAPE_ROUNDED, colors.outlineVariant),
            Alignment.Center,
        ) { Symbol("add", size = 18.dp, tint = colors.onSurfaceVariant) }
    }
}

@Composable
private fun ActChip(act: PlanAct, small: Boolean, modifier: Modifier = Modifier) {
    val icon = act.icon
    if (small && icon == null) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.padding(if (small) 4.dp else 8.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = if (small) 5.dp else 10.dp, vertical = 5.dp),
        Arrangement.spacedBy(4.dp),
        Alignment.CenterVertically,
    ) {
        if (icon != null) Symbol(icon, size = 14.dp, tint = colors.onSurface)
        if (!small) {
            Text(act.words, color = colors.onSurface, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
