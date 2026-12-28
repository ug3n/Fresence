package app.fresence.ui.connection

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ServerNoticeView
import app.fresence.ui.BarGlyph
import app.fresence.ui.BarPanel
import app.fresence.ui.BarPanelInset
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.notice_bell
import app.fresence.ui.resources.notice_bell_unread
import app.fresence.ui.resources.notice_from_owner
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.fill
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import org.jetbrains.compose.resources.stringResource

private val BellDisc = 32.dp
private val UnreadDot = 8.dp
private val UnreadDotInset = 4.dp
private val NoticeCorner = 20.dp
internal const val NOTICE_BELL_TAG = "notice_bell"
internal const val NOTICE_DOT_TAG = "notice_dot"
internal const val NOTICE_PANEL_TAG = "notice_panel"

@Composable
internal fun ServerBell(host: ConnectionPanelHost) {
    val state = host.state.notice ?: return
    val notice by state.notice.collectAsStateWithLifecycle()
    AnimatedVisibility(
        notice != null,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + expandHorizontally(Motion.page(IntSize.VisibilityThreshold)),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + shrinkHorizontally(Motion.page(IntSize.VisibilityThreshold)),
    ) {
        val unread = lastWhile(notice?.read == false, notice != null)
        BellButton(
            unread = unread && !host.noticeOpen,
            open = host.noticeOpen,
            onClick = { host.noticeOpen = !host.noticeOpen },
            Modifier.onGloballyPositioned { host.iconPlaced(HostPanel.NOTICE, it) },
        )
    }
}

@Composable
private fun BellButton(unread: Boolean, open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(if (unread) Res.string.notice_bell_unread else Res.string.notice_bell)
    Tooltip(description) {
        IconButton(onClick = onClick, modifier = modifier.size(48.dp).testTag(NOTICE_BELL_TAG), shapes = IconButtonDefaults.shapes()) {
            val disc by animateColorAsState(
                if (open) colors.secondaryContainer else Color.Transparent,
                MaterialTheme.motionScheme.defaultEffectsSpec(),
            )
            Box(Modifier.size(BellDisc).fill({ disc }, CircleShape), contentAlignment = Alignment.Center) {
                Symbol("notifications", size = BarGlyph, tint = colors.onSurface, contentDescription = description)
                AnimatedVisibility(
                    unread,
                    Modifier.align(Alignment.TopEnd).padding(top = UnreadDotInset, end = UnreadDotInset),
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                ) {
                    Box(Modifier.size(UnreadDot).background(colors.primary, CircleShape).testTag(NOTICE_DOT_TAG))
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
internal fun ServerNoticeLayer(state: NoticeState, host: ConnectionPanelHost) {
    val notice by state.notice.collectAsStateWithLifecycle()
    val open = host.noticeOpen
    LaunchedEffect(host, open, notice == null) { if (notice == null) host.noticeOpen = false }
    LaunchedEffect(state, open, notice?.id) { if (open) notice?.takeUnless { it.read }?.let { state.markRead(it.id) } }
    val content = lastWhile(notice, notice != null)
    BarPanel(
        open = open && notice != null,
        anchor = { host.anchor },
        onClose = { host.noticeOpen = false },
        pane = stringResource(Res.string.notice_from_owner),
        tag = NOTICE_PANEL_TAG,
    ) {
        content?.let { NoticeRow(it) }
    }
}

@Composable
private fun NoticeRow(notice: ServerNoticeView) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)).verticalScroll(rememberScrollState()).padding(BarPanelInset),
    ) {
        Row(
            Modifier.fillMaxWidth().background(colors.surfaceContainerHighest, RoundedCornerShape(NoticeCorner)).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Symbol("campaign", size = 24.dp, tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.notice_from_owner), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                Text(notice.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                Text(agoText(notice.sentAt), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
