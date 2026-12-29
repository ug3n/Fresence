package app.fresence.ui.connection

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.ClientError
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.ui.BarPanel
import app.fresence.ui.BarPanelInset
import app.fresence.ui.BarScrim
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.model.roomLabel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connection_connecting_body
import app.fresence.ui.resources.connection_data_age
import app.fresence.ui.resources.connection_diverged_line
import app.fresence.ui.resources.connection_diverged_title
import app.fresence.ui.resources.connection_fork_line
import app.fresence.ui.resources.connection_fork_title
import app.fresence.ui.resources.connection_line_account_waits
import app.fresence.ui.resources.connection_line_delete
import app.fresence.ui.resources.connection_line_sending
import app.fresence.ui.resources.connection_line_waits
import app.fresence.ui.resources.connection_open
import app.fresence.ui.resources.connection_own_fork_title
import app.fresence.ui.resources.connection_reason_offline
import app.fresence.ui.resources.connection_row_account
import app.fresence.ui.resources.connection_row_audience
import app.fresence.ui.resources.connection_row_avatar
import app.fresence.ui.resources.connection_row_clip
import app.fresence.ui.resources.connection_row_delete
import app.fresence.ui.resources.connection_row_join
import app.fresence.ui.resources.connection_row_join_refused
import app.fresence.ui.resources.connection_row_join_room
import app.fresence.ui.resources.connection_row_notify
import app.fresence.ui.resources.connection_row_photo
import app.fresence.ui.resources.connection_row_sticker
import app.fresence.ui.resources.connection_row_sticker_removal
import app.fresence.ui.resources.connection_unnamed_fork_title
import app.fresence.ui.resources.connection_unreached
import app.fresence.ui.resources.home_account_failed
import app.fresence.ui.resources.home_account_limited
import app.fresence.ui.resources.home_account_limited_minutes
import app.fresence.ui.resources.home_room_failed
import app.fresence.ui.resources.outbox_cancel
import app.fresence.ui.resources.outbox_failed_clip
import app.fresence.ui.resources.outbox_failed_photo
import app.fresence.ui.resources.outbox_reason_rejected
import app.fresence.ui.resources.outbox_reason_too_large
import app.fresence.ui.resources.outbox_reason_unreadable
import app.fresence.ui.resources.outbox_remove
import app.fresence.ui.resources.outbox_sending
import app.fresence.ui.resources.outbox_soon
import app.fresence.ui.resources.room_connecting
import app.fresence.ui.resources.room_no_internet
import app.fresence.ui.resources.room_server_down
import app.fresence.ui.viewmodel.roomErrorText
import app.fresence.uikit.Button
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.limitText
import app.fresence.uikit.resources.action_retry
import app.fresence.uikit.resources.error_room_gone
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.coarseSpan
import app.fresence.uikit.time.spanAgo
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.fresence.uikit.resources.Res as KitRes

private val SegmentOuter = 20.dp
private val SegmentInner = 6.dp
private val RowGap = 2.dp
private val RowMinHeight = 64.dp
private val CancelSize = 48.dp
private const val PERCENT = 100
internal const val CONNECTION_PANEL_TAG = "connection_panel"

internal enum class HostPanel { CONNECTION, NOTICE }

@Stable
class ConnectionPanelHost(val state: ConnectionState) {
    private var shown by mutableStateOf<HostPanel?>(null)

    var open: Boolean
        get() = shown == HostPanel.CONNECTION
        set(value) = show(HostPanel.CONNECTION, value)

    internal var noticeOpen: Boolean
        get() = shown == HostPanel.NOTICE
        set(value) = show(HostPanel.NOTICE, value)

    internal var anchor: LayoutCoordinates? = null

    /** What the header this host anchors says of a tile being drawn. */
    internal var tileSign by mutableStateOf<(@Composable () -> Unit)?>(null)

    private val icons = mutableMapOf<HostPanel, LayoutCoordinates>()

    internal fun iconPlaced(panel: HostPanel, at: LayoutCoordinates) {
        icons[panel] = at
    }

    internal fun tapOutside(at: Offset) {
        val tapped = icons.entries.firstOrNull { (_, icon) -> icon.isAttached && at in icon.boundsInWindow() }?.key
        shown = tapped?.takeIf { it != shown }
    }

    private fun show(panel: HostPanel, open: Boolean) {
        if (open) {
            shown = panel
        } else if (shown == panel) {
            shown = null
        }
    }
}

@Stable
internal class ConnectionPanelEvents(
    val close: () -> Unit,
    val retryProblem: () -> Unit,
    val retry: (PendingRow) -> Unit,
    val cancel: (PendingRow) -> Unit,
    val retryAccount: () -> Unit,
)

private sealed interface PanelItem {
    val key: String

    data class Network(val trouble: Trouble) : PanelItem {
        override val key = "trouble"
    }

    data class Account(val problem: AccountProblem.Refused) : PanelItem {
        override val key = "account"
    }

    data class Problem(val problem: RoomProblem) : PanelItem {
        override val key = "problem"
    }

    data class Pending(val row: PendingRow, override val key: String) : PanelItem

    data class Warning(val warning: ServerWarning) : PanelItem {
        override val key = "warning-$warning"
    }
}

private fun ConnectionUi.items(): List<PanelItem> {
    val seen = mutableMapOf<String, Int>()
    fun key(base: String) = base + "#" + (seen.getOrElse(base) { 0 } + 1).also { seen[base] = it }
    return buildList {
        account?.let { add(PanelItem.Account(it)) }
        problem?.let { add(PanelItem.Problem(it)) }
        trouble?.takeUnless { problem?.error == ClientError.Offline }?.let { add(PanelItem.Network(it)) }
        rows.forEach { add(PanelItem.Pending(it, key(it.key))) }
        warnings.forEach { add(PanelItem.Warning(it)) }
    }
}

private fun segment(index: Int, count: Int): Shape {
    val top = if (index == 0) SegmentOuter else SegmentInner
    val bottom = if (index == count - 1) SegmentOuter else SegmentInner
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConnectionPanelLayer(host: ConnectionPanelHost) {
    val state = host.state
    val ui by state.ui.collectAsStateWithLifecycle()
    val events = remember(host) {
        ConnectionPanelEvents(
            close = { host.open = false },
            retryProblem = state::retryProblem,
            retry = state::retry,
            cancel = state::cancel,
            retryAccount = state::retryAccount,
        )
    }
    LaunchedEffect(ui.flagged) { if (!ui.flagged) host.open = false }
    LaunchedEffect(host) {
        var wasOpen = false
        snapshotFlow { host.open }.collect { open ->
            if (wasOpen && !open) state.acknowledgeProblem()
            wasOpen = open
        }
    }
    BarScrim(host.open || host.noticeOpen, host::tapOutside)
    ConnectionPanelContent(ui, host.open, { host.anchor }, events)
    state.notice?.let { ServerNoticeLayer(it, host) }
}

@Composable
internal fun ConnectionPanelContent(ui: ConnectionUi, open: Boolean, anchor: () -> LayoutCoordinates?, events: ConnectionPanelEvents) {
    val content = lastWhile(ui, ui.flagged)
    BarPanel(open, anchor, events.close, stringResource(Res.string.connection_open), CONNECTION_PANEL_TAG) { PanelRows(events, content) }
}

@Composable
private fun PanelRows(events: ConnectionPanelEvents, ui: ConnectionUi) {
    val items = ui.items()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fadeOut = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LazyColumn(
        Modifier.animateContentSize(Motion.panel(IntSize.VisibilityThreshold)).padding(BarPanelInset),
        verticalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
            val shape = segment(index, items.size)
            val placed = Modifier.animateItem(fadeInSpec = fade, placementSpec = Motion.panel(IntOffset.VisibilityThreshold), fadeOutSpec = fadeOut)
            Box(placed) {
                when (item) {
                    is PanelItem.Account -> AccountRow(events, item.problem, ui.accountTrying, shape)
                    is PanelItem.Problem -> ProblemRow(events, item.problem, ui, shape)
                    is PanelItem.Network -> TroubleRow(item.trouble, ui, shape)
                    is PanelItem.Pending -> PendingRowView(events, item.row, ui.trouble == null, shape, ui.failures[item.row.key])
                    is PanelItem.Warning -> WarningRow(item.warning, shape)
                }
            }
        }
    }
}

@Composable
private fun SegmentRow(shape: Shape, glyph: @Composable () -> Unit, trailing: (@Composable () -> Unit)?, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = RowMinHeight).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(start = 16.dp, end = if (trailing != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { glyph() }
        Column(Modifier.weight(1f)) { content() }
        trailing?.let { Box(Modifier.size(CancelSize), contentAlignment = Alignment.Center) { it() } }
    }
}

@Composable
private fun RowText(
    title: String,
    line: String?,
    lineColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    titleStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    titleLines: Int = 2,
    live: Boolean = false,
) {
    Column {
        Text(title, style = titleStyle, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
        val said = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
        line?.let { Text(it, said, style = MaterialTheme.typography.bodyMedium, color = lineColor, maxLines = 3, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun CloseButton(description: String, onClick: () -> Unit) {
    Tooltip(description) {
        IconButton(onClick = onClick, modifier = Modifier.size(CancelSize), shapes = IconButtonDefaults.shapes()) {
            Symbol("close", size = 20.dp, contentDescription = description)
        }
    }
}

@Composable
private fun TroubleRow(trouble: Trouble, ui: ConnectionUi, shape: Shape) {
    val colors = MaterialTheme.colorScheme
    val now by LocalNow.current
    SegmentRow(
        shape,
        glyph = {
            when (trouble) {
                Trouble.NO_NETWORK, Trouble.UNREACHED -> Symbol("wifi_off", size = 24.dp, tint = colors.onSurfaceVariant)
                Trouble.SERVER_DOWN -> Symbol("cloud_off", size = 24.dp, tint = colors.onSurfaceVariant)
                Trouble.CONNECTING ->
                    CircularProgressIndicator(Modifier.size(22.dp), color = colors.onSurfaceVariant, strokeWidth = 2.dp, trackColor = Color.Transparent)
            }
        },
        trailing = null,
    ) {
        val title = stringResource(
            when (trouble) {
                Trouble.NO_NETWORK -> Res.string.room_no_internet
                Trouble.SERVER_DOWN -> Res.string.room_server_down
                Trouble.CONNECTING -> Res.string.room_connecting
                Trouble.UNREACHED -> Res.string.connection_unreached
            },
        )
        val age = ui.dataAge(now)
        val line = when {
            trouble == Trouble.CONNECTING -> stringResource(Res.string.connection_connecting_body)
            age != null -> stringResource(Res.string.connection_data_age, spanAgo(coarseSpan(age)))
            else -> null
        }
        RowText(title, line, titleStyle = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun AccountRow(events: ConnectionPanelEvents, problem: AccountProblem.Refused, trying: Boolean, shape: Shape) {
    val title = when (problem) {
        is AccountProblem.Limited -> problem.minutes?.let { pluralStringResource(Res.plurals.home_account_limited_minutes, it, it) }
            ?: stringResource(Res.string.home_account_limited)
        AccountProblem.Failed -> stringResource(Res.string.home_account_failed)
        AccountProblem.NoRoom -> stringResource(Res.string.home_room_failed)
    }
    ErrorRow(shape, "error", title, line = null, onRetry = events.retryAccount, trying)
}

@Composable
private fun ProblemRow(events: ConnectionPanelEvents, problem: RoomProblem, ui: ConnectionUi, shape: Shape) {
    val now by LocalNow.current
    val offline = problem.error == ClientError.Offline && ui.trouble != null
    val glyph = when {
        problem.error != ClientError.Offline -> "error"
        ui.trouble == Trouble.SERVER_DOWN -> "cloud_off"
        else -> "wifi_off"
    }
    val age = ui.dataAge(now)?.takeIf { offline }
    val line = age?.let { stringResource(Res.string.connection_data_age, spanAgo(coarseSpan(it))) }
    ErrorRow(shape, glyph, roomErrorText(problem.error), line, onRetry = events.retryProblem.takeIf { problem.retry != null })
}

@Composable
private fun ErrorRow(shape: Shape, glyph: String, title: String, line: String?, onRetry: (() -> Unit)?, trying: Boolean = false) {
    SegmentRow(shape, glyph = { Symbol(glyph, size = 24.dp, tint = MaterialTheme.colorScheme.error) }, trailing = null) {
        RowText(title, line, titleStyle = MaterialTheme.typography.titleSmall, titleLines = Int.MAX_VALUE)
        if (onRetry != null) {
            Button(onClick = onRetry, modifier = Modifier.padding(top = 8.dp), enabled = !trying, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(KitRes.string.action_retry))
            }
        }
    }
}

@Composable
private fun PendingRowView(events: ConnectionPanelEvents, row: PendingRow, online: Boolean, shape: Shape, failure: ClientError?) {
    val colors = MaterialTheme.colorScheme
    val failed = row.failed
    SegmentRow(
        shape,
        glyph = { Symbol(row.write.kind.glyph(), size = 24.dp, tint = if (failed) colors.error else colors.onSurfaceVariant) },
        trailing = if (row.canCancel) {
            { CloseButton(stringResource(if (row.canRetry || !failed) Res.string.outbox_cancel else Res.string.outbox_remove)) { events.cancel(row) } }
        } else {
            null
        },
    ) {
        val line = failure?.let { roomErrorText(it) } ?: row.line(online)
        RowText(row.title(), line, if (failed || failure != null) colors.error else colors.onSurfaceVariant, live = failure != null)
        (row.write.state as? PendingState.Sending)?.takeIf { it.progress > 0f }?.let { sending ->
            LinearProgressIndicator(progress = { sending.progress }, Modifier.padding(top = 8.dp).fillMaxWidth(), drawStopIndicator = {})
        }
        if (row.canRetry) {
            Button(onClick = { events.retry(row) }, modifier = Modifier.padding(top = 8.dp), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(KitRes.string.action_retry))
            }
        }
    }
}

@Composable
private fun WarningRow(warning: ServerWarning, shape: Shape) {
    SegmentRow(shape, glyph = { Symbol("gpp_maybe", size = 24.dp, tint = MaterialTheme.colorScheme.error) }, trailing = null) {
        val title = when (warning) {
            is ServerWarning.Diverged -> stringResource(Res.string.connection_diverged_title, warning.name)
            ServerWarning.OwnFork -> stringResource(Res.string.connection_own_fork_title)
            is ServerWarning.MemberFork ->
                warning.name?.let { stringResource(Res.string.connection_fork_title, it) } ?: stringResource(Res.string.connection_unnamed_fork_title)
        }
        val line = if (warning is ServerWarning.Diverged) Res.string.connection_diverged_line else Res.string.connection_fork_line
        RowText(title, stringResource(line), titleStyle = MaterialTheme.typography.titleSmall)
    }
}

private fun PendingKind.glyph() = when (this) {
    PendingKind.Account, PendingKind.Avatar -> "account_circle"
    PendingKind.Photo -> "photo_camera"
    PendingKind.Clip -> "videocam"
    PendingKind.Delete -> "delete"
    PendingKind.Audience -> "group"
    PendingKind.Notify -> "notifications_active"
    PendingKind.Sticker, PendingKind.StickerRemoval -> "sticky_note_2"
    PendingKind.Join -> "hourglass_top"
}

@Composable
private fun PendingRow.title(): String = stringResource(
    when (write.kind) {
        PendingKind.Account -> Res.string.connection_row_account
        PendingKind.Avatar -> Res.string.connection_row_avatar
        PendingKind.Photo -> if (failed) Res.string.outbox_failed_photo else Res.string.connection_row_photo
        PendingKind.Clip -> if (failed) Res.string.outbox_failed_clip else Res.string.connection_row_clip
        PendingKind.Delete -> Res.string.connection_row_delete
        PendingKind.Audience -> Res.string.connection_row_audience
        PendingKind.Notify -> Res.string.connection_row_notify
        PendingKind.Sticker -> Res.string.connection_row_sticker
        PendingKind.StickerRemoval -> Res.string.connection_row_sticker_removal
        PendingKind.Join -> if (failed) Res.string.connection_row_join_refused else Res.string.connection_row_join
    },
)

@Composable
private fun PendingRow.line(online: Boolean): String? {
    val target = write.target
    if (write.kind == PendingKind.Join && target is PendingTarget.Join) {
        return stringResource(Res.string.connection_row_join_room, roomLabel(target.roomName.value))
    }
    return when (val state = write.state) {
        is PendingState.Held -> stringResource(limitText(state.error))
        is PendingState.Failed -> stringResource(state.error.reasonText())
        is PendingState.Sending ->
            if (state.progress > 0f) {
                stringResource(Res.string.outbox_sending, "${(state.progress * PERCENT).toInt()}%")
            } else {
                stringResource(Res.string.connection_line_sending)
            }
        PendingState.Waiting -> stringResource(
            when {
                write.kind == PendingKind.Delete -> Res.string.connection_line_delete
                online -> Res.string.outbox_soon
                write.kind == PendingKind.Account || write.kind == PendingKind.Avatar -> Res.string.connection_line_account_waits
                else -> Res.string.connection_line_waits
            },
        )
    }
}

internal fun ClientError.reasonText() = when {
    roomGone -> KitRes.string.error_room_gone
    this is ClientError.Limit && reason.endsWith("too_large") -> Res.string.outbox_reason_too_large
    this is ClientError.Failed && reason in unreadable -> Res.string.outbox_reason_unreadable
    this == ClientError.Offline -> Res.string.connection_reason_offline
    else -> Res.string.outbox_reason_rejected
}
