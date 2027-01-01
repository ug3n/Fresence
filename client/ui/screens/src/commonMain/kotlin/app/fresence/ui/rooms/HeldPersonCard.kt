package app.fresence.ui.rooms

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.cat.keepsClearOfCat
import app.fresence.card.scene.LocalTileActs
import app.fresence.model.SealedView
import app.fresence.model.WidgetView
import app.fresence.ui.model.PersonUi
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.hold_hides_all
import app.fresence.ui.resources.home_sample_status
import app.fresence.ui.room.HeldCard
import app.fresence.ui.room.HoldAnchor
import app.fresence.ui.room.HoldStep
import app.fresence.ui.room.HoldTarget
import app.fresence.ui.room.PencilRoom
import app.fresence.ui.room.QuickButton
import app.fresence.ui.room.holdAnchor
import app.fresence.ui.room.holdAnchorWhile
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.LocalTileInspector
import app.fresence.uikit.motion.KeyedContent
import app.fresence.uikit.theme.FocusLayer
import app.fresence.uikit.theme.TextFocusBleed
import org.jetbrains.compose.resources.stringResource

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun CardHeader(
    card: PersonUi,
    target: HoldTarget,
    held: HeldCard,
    computer: WidgetView?,
    ownName: OwnNameSlot?,
    onExampleTap: (() -> Unit)?,
    avatar: @Composable () -> Unit,
) {
    Row(
        Modifier.holdAnchor(held, HoldAnchor.HEADER),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CardPadding),
    ) {
        avatar()
        HeaderText(card, held, computer, ownName, onExampleTap)
        val acts = LocalTileActs.current as? OwnTileActs
        Box(contentAlignment = Alignment.CenterEnd) {
            if (!card.example) {
                QuickButton(target, hidden = card.card.sealed != null, held, covered = { acts?.coversQuickButton == true }, Modifier.keepsClearOfCat())
            }
            TileUndoPill(Modifier.keepsClearOfCat())
        }
    }
}

@Composable
@NonRestartableComposable
private fun RowScope.HeaderText(card: PersonUi, held: HeldCard, computer: WidgetView?, ownName: OwnNameSlot?, onExampleTap: (() -> Unit)?) {
    val view = card.card
    val heldStep = held.step
    val pencils = card.me && heldStep != null
    val heldHidden = view.sealed.takeIf { pencils && heldStep != HoldStep.HIDE }
    val line = statusLine(card, heldStep, heldHidden, computer)
    val tapLayer = FocusLayer(MaterialTheme.shapes.extraSmall, bleed = TextFocusBleed)
    val exampleTap = onExampleTap?.let { Modifier.clickable(interactionSource = null, indication = tapLayer, onClick = it) } ?: Modifier
    val lineSource = listOf(computer?.device, view.sealed?.note, card.presence::class, heldStep == HoldStep.HIDE, heldHidden != null)
    val renamable = pencils && heldStep == HoldStep.MAIN && view.sealed == null
    val nameAnchor = Modifier.padding(end = if (renamable) PencilRoom else 0.dp).holdAnchorWhile(held, HoldAnchor.NAME, pencils)
    val notable = pencils && (heldStep == HoldStep.HIDE || view.sealed != null)
    Column(Modifier.weight(1f)) {
        if (ownName != null) {
            // Whole from the first frame of the close: the handle's pencil fades out over it.
            Box(nameAnchor.keepsClearOfCat()) { ownName(held.nameEdit, !pencils) }
        } else {
            Text(
                view.name.value,
                modifier = nameAnchor.keepsClearOfCat(),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        KeyedContent(line to lineSource, transitionSpec = { LineSwap }, contentKey = { it.second }, label = "header_line") { (text, _) ->
            if (text != null) {
                val arrived = transition.targetState == EnterExitState.Visible
                val room = exampleTap.padding(end = if (notable) PencilRoom else 0.dp)
                StatusLine(text, card.me, room.holdAnchorWhile(held, HoldAnchor.LINE, arrived && notable).keepsClearOfCat())
            }
        }
    }
}

@Composable
private fun statusLine(card: PersonUi, heldStep: HoldStep?, heldHidden: SealedView?, computer: WidgetView?): String? = when {
    heldStep == HoldStep.HIDE -> stringResource(Res.string.hold_hides_all)
    heldHidden != null -> hiddenLine(heldHidden) ?: headerLine(card)
    card.example && card.card.sealed == null -> stringResource(Res.string.home_sample_status)
    else -> computer?.let { deviceWord(it.device) } ?: headerLine(card)
}

@Composable
@NonRestartableComposable
private fun StatusLine(text: String, own: Boolean, modifier: Modifier = Modifier) {
    val tile = InspectedTile(own = own, grid = "header", index = 0, type = "status", place = "")
    val inspected = LocalTileInspector.current?.tracked(tile)
    Text(
        text,
        modifier = (inspected ?: Modifier).then(modifier),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
