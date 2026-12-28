package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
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
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.ui.model.SealedUi
import app.fresence.ui.model.SealedWhy
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.joining_remind
import app.fresence.ui.resources.joining_reminder
import app.fresence.ui.resources.leave_confirm
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.roomcards_joins
import app.fresence.ui.resources.roomcards_joins_unnamed
import app.fresence.ui.resources.roomcards_refused
import app.fresence.ui.resources.roomcards_sealed_opening
import app.fresence.ui.resources.roomcards_sealed_opens
import app.fresence.ui.resources.roompage_hidden
import app.fresence.ui.resources.roompage_leave_summary
import app.fresence.ui.resources.roompage_leave_title
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.swapInPlace
import app.fresence.uikit.theme.cardSurface
import org.jetbrains.compose.resources.stringResource

private const val LINE_MAX_LINES = 3

@Composable
private fun StateRow(badge: @Composable () -> Unit, title: String, line: String, below: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.cardSurface) {
        Column(Modifier.padding(CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CardPadding)) {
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
            below()
        }
    }
}

@Composable
internal fun WaitingActions(room: String, onLeave: () -> Unit) {
    val runner = LocalRunner.current
    val reminder = stringResource(Res.string.joining_reminder)
    var confirming by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = { confirming = true },
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(Res.string.leave_confirm)) }
        TextButton(onClick = { runner.share(reminder) }, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.joining_remind))
        }
    }
    if (confirming) ConfirmLeave(room, onLeave, onDismiss = { confirming = false })
}

@Composable
internal fun ConfirmLeave(room: String, onLeave: () -> Unit, onDismiss: () -> Unit) = ConfirmDialog(
    title = stringResource(Res.string.roompage_leave_title, room),
    body = stringResource(Res.string.roompage_leave_summary),
    confirm = stringResource(Res.string.leave_confirm),
    onConfirm = onLeave,
    onDismiss = onDismiss,
)

@Composable
private fun LockIcon() = Symbol("lock", Modifier.padding(end = 8.dp), size = 24.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun waitingLine(why: SealedWhy.KeyMissing, name: String?) = when {
    why.online -> stringResource(Res.string.roomcards_sealed_opening)
    !why.joining -> stringResource(Res.string.roomcards_sealed_opens)
    name != null -> stringResource(Res.string.roomcards_joins, name)
    else -> stringResource(Res.string.roomcards_joins_unnamed)
}

@Composable
fun SealedRow(card: SealedUi, modifier: Modifier = Modifier, below: @Composable () -> Unit = {}) {
    val name = card.name ?: stringResource(Res.string.member_unnamed)
    Box(modifier) {
        when (val why = card.why) {
            is SealedWhy.KeyMissing -> StateRow(
                { Avatar(name, if (why.online) Presence.Online else Presence.Unknown, 40.dp) },
                name,
                waitingLine(why, card.name),
                below = { if (why.joining) below() },
            )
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
