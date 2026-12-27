package app.fresence.ui.rooms

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.InvitePreviewView
import app.fresence.model.RoomId
import app.fresence.ui.avatar.initial
import app.fresence.ui.model.JoinProblem
import app.fresence.ui.offer.Notch
import app.fresence.ui.offer.NotchedShape
import app.fresence.ui.offer.TicketTint
import app.fresence.ui.offer.outline
import app.fresence.ui.offer.ticketTint
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.invite_offline
import app.fresence.ui.resources.invite_offline_hint
import app.fresence.ui.resources.join_action
import app.fresence.ui.resources.join_banned
import app.fresence.ui.resources.join_gone
import app.fresence.ui.resources.join_invalid
import app.fresence.ui.resources.join_invited
import app.fresence.ui.resources.join_invited_unnamed
import app.fresence.ui.resources.join_not_now
import app.fresence.ui.resources.join_other_server
import app.fresence.ui.resources.join_title_banned
import app.fresence.ui.resources.join_title_failed
import app.fresence.ui.resources.join_title_full
import app.fresence.ui.resources.join_title_gone
import app.fresence.ui.resources.join_title_invalid
import app.fresence.ui.resources.join_title_other_server
import app.fresence.ui.resources.join_title_update
import app.fresence.ui.resources.join_update
import app.fresence.uikit.Disclosed
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.PressSurface
import app.fresence.uikit.Symbol
import app.fresence.uikit.TextButton
import app.fresence.uikit.fill
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.error_failed
import app.fresence.uikit.resources.error_invite_expired
import app.fresence.uikit.resources.error_unreachable
import app.fresence.uikit.resources.limit_invite_full
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val JoinGap = 8.dp
private val JoinHeight = 56.dp
private val DismissModifier = Modifier.fillMaxWidth().heightIn(min = JoinHeight)
private val StubHeight = 72.dp
private val InviterSize = 64.dp
private val SpinnerSize = 40.dp
private val retryable = setOf(JoinProblem.Offline, JoinProblem.Failed)

private enum class Stub { AsksLink, Join, Joining, Retry }

@Composable
fun JoinSheet(state: JoinState, platform: Platform, onLeave: (joined: RoomId?) -> Unit, modifier: Modifier = Modifier) {
    key(state) {
        val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
        val padding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)
        val ui by state.uiState.collectAsStateWithLifecycle()
        HapticOnChange(
            when {
                ui.joined != null -> Haptic.JOINED
                ui.problem != null -> Haptic.JOIN_FAILED
                else -> null
            },
        )
        val leave = { onLeave(state.uiState.value.joined) }
        val clipboard = LocalClipboard.current
        FresenceSheet(
            leave,
            dismissible = ui.dismissible,
            padding = padding,
            spacing = 0.dp,
            withKeyboard = true,
            modifier = modifier,
            closing = ui.leaving,
            dialog = dialog,
        ) {
            JoinSheetContent(ui, ticketTint(platform), state::join, state::refuse) {
                CompositionLocalProvider(LocalClipboard provides clipboard) { LinkEntry(platform, state::enter, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Suppress("ktlint:compose:modifier-missing-check")
@Composable
fun ColumnScope.JoinSheetContent(ui: JoinUiState, tint: TicketTint, onJoin: () -> Unit, onDismiss: () -> Unit, linkEntry: @Composable () -> Unit = {}) {
    val preview = ui.preview
    val problem = ui.problem
    val canJoin = (preview != null && problem == null) || problem in retryable
    val torn = canJoin || ui.asksLink
    val stub = when {
        !torn -> null
        ui.asksLink -> Stub.AsksLink
        ui.joining || ui.joined != null || ui.remembered -> Stub.Joining
        problem != null -> Stub.Retry
        else -> Stub.Join
    }
    val colors = MaterialTheme.colorScheme
    val stubFill = animateColorAsState(if (ui.asksLink) colors.surfaceContainerHighest else colors.primary, MaterialTheme.motionScheme.defaultEffectsSpec())
    val joint = if (torn) Notch.BOTTOM else Notch.NONE
    Surface(
        shape = NotchedShape(joint),
        color = tint.fill,
        contentColor = tint.content,
        modifier = Modifier.fillMaxWidth().outline(joint, tint.outline),
    ) {
        AnimatedContent(ui.asksLink, transitionSpec = { lineSwap() }, label = "join_ticket") { asks ->
            if (asks) Box(Modifier.padding(24.dp)) { linkEntry() } else InviteRow(ui, tint)
        }
    }
    Disclosed(stub) { shown ->
        PressSurface(
            onClick = onJoin,
            enabled = canJoin && shown != Stub.Joining,
            shape = NotchedShape(Notch.TOP),
            color = Color.Transparent,
            contentColor = colors.onPrimary,
            modifier = Modifier.fillMaxWidth().height(StubHeight).fill({ stubFill.value }, NotchedShape(Notch.TOP)),
        ) {
            AnimatedContent(shown, transitionSpec = { labelSwap() }, contentAlignment = Alignment.Center, label = "join_action") { label ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    when (label) {
                        Stub.Joining -> LoadingIndicator(Modifier.size(SpinnerSize), color = colors.onPrimary)
                        Stub.AsksLink -> JoinLabel(colors.onSurfaceVariant)
                        Stub.Join -> JoinLabel(colors.onPrimary)
                        Stub.Retry -> {
                            Symbol("refresh", size = 24.dp)
                            Text(stringResource(KitRes.string.action_retry), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    Disclosed(Unit.takeIf { torn }, gap = JoinGap) {
        TextButton(onClick = onDismiss, enabled = ui.dismissible, modifier = DismissModifier, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.join_not_now))
        }
    }
}

@Composable
private fun RowScope.JoinLabel(ink: Color) {
    Text(stringResource(Res.string.join_action), color = ink, style = MaterialTheme.typography.titleLarge, maxLines = 1)
    Symbol("arrow_forward", size = 24.dp, tint = ink)
}

@Composable
private fun InviteRow(ui: JoinUiState, tint: TicketTint) {
    val preview = ui.preview
    val problem = ui.problem
    val mark = problem?.takeIf { preview == null }
    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            preview != null || mark != null,
            enter = fadeIn(Motion.swapInOverlap) + expandHorizontally(Motion.panel(IntSize.VisibilityThreshold)),
            exit = fadeOut(Motion.swapOut) + shrinkHorizontally(Motion.shrinkAfterSwapOut),
        ) {
            Row {
                Crossfade(mark, animationSpec = Motion.crossfade()) { shown ->
                    if (shown != null) TicketMark { TicketMarkSymbol(problemSymbol(shown)) } else Inviter(preview?.inviterName?.value.orEmpty())
                }
                Spacer(Modifier.width(16.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Disclosed(preview?.inviterName?.value ?: mark?.let { problemTitle(it) }) {
                Text(it, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Disclosed(Unit.takeIf { preview != null || problem != null }) {
                AnimatedContent(problem, Modifier.fillMaxWidth(), transitionSpec = { lineSwap() }, label = "join_line") { shown ->
                    if (shown != null) {
                        val text = if (preview == null && shown == JoinProblem.Offline) {
                            stringResource(Res.string.invite_offline_hint)
                        } else {
                            problemText(shown, preview?.inviterName?.value, preview?.server)
                        }
                        Text(text, style = MaterialTheme.typography.bodyLarge, color = tint.detail)
                    } else if (preview != null) {
                        InvitedTo(preview, tint)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TicketMark(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(InviterSize).clearAndSetSemantics {}.background(colors.secondaryContainer, MaterialShapes.Cookie9Sided.toShape()),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onSecondaryContainer, content)
    }
}

@Composable
internal fun TicketMarkSymbol(name: String) = Symbol(name, size = 32.dp)

private fun problemSymbol(problem: JoinProblem) = when (problem) {
    JoinProblem.InvalidLink -> "link_off"
    JoinProblem.Gone -> "timer_off"
    JoinProblem.Banned -> "block"
    JoinProblem.OtherServer -> "dns"
    JoinProblem.UpdateNeeded -> "system_update"
    JoinProblem.InviteFull -> "group_off"
    JoinProblem.Offline -> "cloud_off"
    JoinProblem.Failed -> "error"
}

@Composable
private fun problemTitle(problem: JoinProblem): String = stringResource(
    when (problem) {
        JoinProblem.InvalidLink -> Res.string.join_title_invalid
        JoinProblem.Gone -> Res.string.join_title_gone
        JoinProblem.Banned -> Res.string.join_title_banned
        JoinProblem.OtherServer -> Res.string.join_title_other_server
        JoinProblem.UpdateNeeded -> Res.string.join_title_update
        JoinProblem.InviteFull -> Res.string.join_title_full
        JoinProblem.Offline -> Res.string.invite_offline
        JoinProblem.Failed -> Res.string.join_title_failed
    },
)

@Composable
private fun Inviter(name: String) = TicketMark {
    Text(name.initial().orEmpty(), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun InvitedTo(preview: InvitePreviewView, tint: TicketTint) {
    val named = !preview.roomName.isBlank()
    val line = if (named) stringResource(Res.string.join_invited, preview.roomName.value) else stringResource(Res.string.join_invited_unnamed)
    val at = if (named) line.indexOf(preview.roomName.value) else -1
    Text(
        buildAnnotatedString {
            append(line)
            if (at >= 0) addStyle(SpanStyle(color = tint.content, fontWeight = FontWeight.Medium), at, at + preview.roomName.value.length)
        },
        style = MaterialTheme.typography.bodyLarge,
        color = tint.detail,
    )
}

internal fun <S> AnimatedContentTransitionScope<S>.labelSwap(): ContentTransform =
    (fadeIn(Motion.swapInOverlap) togetherWith fadeOut(Motion.swapOut)).using(SizeTransform(clip = false) { _, _ -> snap() })

internal fun <S> AnimatedContentTransitionScope<S>.entrySwap(): ContentTransform =
    (fadeIn(Motion.swapInOverlap) togetherWith fadeOut(Motion.swapOut)).using(SizeTransform(clip = false) { _, _ -> Motion.panel(IntSize.VisibilityThreshold) })

private fun <S> AnimatedContentTransitionScope<S>.lineSwap(): ContentTransform = (fadeIn(Motion.swapInOverlap) togetherWith fadeOut(Motion.swapOut)).using(
    SizeTransform { from, to -> if (to.height < from.height) Motion.shrinkAfterSwapOut else Motion.panel(IntSize.VisibilityThreshold) },
)

@Composable
internal fun problemText(problem: JoinProblem, inviter: String?, server: String?): String = when (problem) {
    JoinProblem.Gone -> inviter?.let { stringResource(Res.string.join_gone, it) } ?: stringResource(KitRes.string.error_invite_expired)
    JoinProblem.Banned -> stringResource(Res.string.join_banned)
    JoinProblem.OtherServer -> stringResource(Res.string.join_other_server, server?.substringAfter("://")?.trimEnd('/').orEmpty())
    JoinProblem.UpdateNeeded -> stringResource(Res.string.join_update)
    JoinProblem.InviteFull -> stringResource(KitRes.string.limit_invite_full)
    JoinProblem.InvalidLink -> stringResource(Res.string.join_invalid)
    JoinProblem.Offline -> stringResource(KitRes.string.error_unreachable)
    JoinProblem.Failed -> stringResource(KitRes.string.error_failed)
}
