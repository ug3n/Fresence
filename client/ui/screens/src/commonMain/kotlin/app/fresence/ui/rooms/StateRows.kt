package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LaunchedAfter
import app.fresence.card.motion.LocalTilesShown
import app.fresence.card.motion.withinAnimationLimit
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.roomcards_joins
import app.fresence.ui.resources.roomcards_joins_unnamed
import app.fresence.ui.resources.roomcards_refused
import app.fresence.ui.resources.roomcards_sealed_opening
import app.fresence.ui.resources.roomcards_sealed_opens
import app.fresence.ui.resources.roompage_hidden
import app.fresence.uikit.Symbol
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.cardSurface
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

private const val LINE_MAX_LINES = 3
private val OpeningMarkDwell = 500.milliseconds

@Composable
private fun StateRow(badge: @Composable () -> Unit, title: String, line: String, trailing: @Composable () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.cardSurface) {
        Row(Modifier.padding(CardPadding), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CardPadding)) {
            badge()
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedContent(line, transitionSpec = { swapInPlace() }, label = "state_line") { shown ->
                    Text(
                        shown,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = LINE_MAX_LINES,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing()
        }
    }
}

@Composable
private fun LockIcon() = Symbol("lock", Modifier.padding(end = 8.dp), size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun waitingLine(why: SealedWhy.KeyMissing, name: String?) = when {
    why.online -> stringResource(Res.string.roomcards_sealed_opening)
    !why.joining -> stringResource(Res.string.roomcards_sealed_opens)
    name != null -> stringResource(Res.string.roomcards_joins, name)
    else -> stringResource(Res.string.roomcards_joins_unnamed)
}

// Building the indicator takes a frame's time on a slow phone, so it waits until a switch to this room is over.
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun OpeningMark(opening: Boolean) {
    val shown by LocalTilesShown.current
    val waiting = opening && shown
    var dwelt by remember(waiting) { mutableStateOf(false) }
    LaunchedAfter(OpeningMarkDwell.takeIf { waiting }, waiting) { dwelt = true }
    AnimatedVisibility(withinAnimationLimit(dwelt), enter = fadeIn(Motion.swapIn), exit = fadeOut(Motion.swapOut)) {
        LoadingIndicator(Modifier.padding(end = 4.dp).size(32.dp))
    }
}

@Composable
fun SealedRow(card: SealedUi, modifier: Modifier = Modifier) {
    val name = card.name ?: stringResource(Res.string.member_unnamed)
    Box(modifier) {
        when (val why = card.why) {
            is SealedWhy.KeyMissing -> StateRow(
                { Avatar(name, if (why.online) Presence.Online else Presence.Unknown, 40.dp) },
                name,
                waitingLine(why, card.name),
            ) {
                OpeningMark(why.online)
            }
            is SealedWhy.Hidden -> StateRow(
                { Avatar(name, Presence.Incognito(why.note, null), 40.dp) },
                name,
                why.note.ifBlank { stringResource(Res.string.roompage_hidden) },
            )
        }
    }
}

@Composable
fun RefusedCard(inviter: String?, modifier: Modifier = Modifier) {
    val name = inviter ?: stringResource(Res.string.member_unnamed)
    Box(modifier) {
        StateRow({ Avatar(name, Presence.Unknown, 40.dp) }, name, stringResource(Res.string.roomcards_refused)) { LockIcon() }
    }
}
