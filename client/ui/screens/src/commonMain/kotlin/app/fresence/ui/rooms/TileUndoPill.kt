package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.LocalTileActs
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.model.tiles.JournalRefusal
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.journal_refused_account_full
import app.fresence.ui.resources.journal_refused_friend_full
import app.fresence.ui.resources.journal_refused_gone
import app.fresence.ui.resources.journal_refused_tile_full
import app.fresence.ui.resources.journal_refused_too_large
import app.fresence.ui.resources.tile_undo_description
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

private val PillHeight = 40.dp
private val PillTarget = 48.dp
private val PillMinWidth = 116.dp
private val RefusedMaxWidth = 200.dp

internal val UndoShown = 6.seconds

internal val JournalRefusal.said
    get() = when (this) {
        JournalRefusal.TOO_LARGE -> Res.string.journal_refused_too_large
        JournalRefusal.GONE -> Res.string.journal_refused_gone
        JournalRefusal.FRIEND_FULL -> Res.string.journal_refused_friend_full
        JournalRefusal.TILE_FULL -> Res.string.journal_refused_tile_full
        JournalRefusal.ACCOUNT_FULL -> Res.string.journal_refused_account_full
    }

internal class UndoWindow(private val scope: CoroutineScope) {
    private var lapse: Job? = null

    fun restart(onLapse: () -> Unit) {
        stop()
        lapse = scope.launch {
            delay(UndoShown)
            onLapse()
        }
    }

    fun stop() {
        lapse?.cancel()
    }
}

@Composable
internal fun TileUndoPill(modifier: Modifier = Modifier) {
    val own = LocalTileActs.current as? OwnTileActs ?: return
    PillWhile(own.last.takeIf { own.refused == null }, modifier) {
        Pill(stringResource(Res.string.tile_undo_description, own.nameOf(it.tile)), own::undo)
    }
    PillWhile(own.refused, modifier) { RefusedPill(it) }
}

@Composable
private fun <T : Any> PillWhile(value: T?, modifier: Modifier = Modifier, pill: @Composable (T) -> Unit) {
    val shown = lastWhile(value, value != null)
    val visible = remember { MutableTransitionState(value != null) }
    visible.targetState = value != null
    if (visible.isIdle && !visible.currentState) return
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible,
        modifier,
        enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(Motion.disclose(Motion.RestFraction), initialScale = 0.8f),
        exit = fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastEffectsSpec(), targetScale = 0.9f),
    ) {
        shown?.let { pill(it) }
    }
}

@Composable
private fun RefusedPill(why: JournalRefusal) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .heightIn(min = PillHeight)
            .widthIn(min = PillMinWidth, max = RefusedMaxWidth)
            .clip(CircleShape)
            .background(colors.errorContainer)
            .padding(horizontal = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(why.said),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onErrorContainer,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Pill(description: String, onUndo: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier
            .height(PillHeight)
            .requiredHeight(PillTarget)
            .claimsHold(cardAmbient().claims)
            .pressable(interactionSource = press, indication = null, onClick = onUndo)
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
        contentAlignment = Alignment.Center,
    ) {
        val colors = MaterialTheme.colorScheme
        Row(
            Modifier
                .height(PillHeight)
                .widthIn(min = PillMinWidth)
                .clip(CircleShape)
                .background(colors.secondaryContainer)
                .indication(press, ripple())
                .padding(horizontal = 16.dp)
                .clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol("undo", size = 20.dp, tint = colors.onSecondaryContainer)
            Text(
                stringResource(Res.string.action_undo),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSecondaryContainer,
                maxLines = 1,
            )
        }
    }
}
