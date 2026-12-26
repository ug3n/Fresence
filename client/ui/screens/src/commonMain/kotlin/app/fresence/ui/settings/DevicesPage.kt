package app.fresence.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.card.tile.BOLT_SYMBOL
import app.fresence.card.tile.Charge
import app.fresence.card.tile.DeviceKindGlyph
import app.fresence.card.tile.MeasureReading
import app.fresence.card.tile.charge
import app.fresence.card.tile.deviceKindName
import app.fresence.card.tile.sourceName
import app.fresence.model.DeviceId
import app.fresence.protocol.NAME_MAX_LENGTH
import app.fresence.ui.AppOnlyItem
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.RowAction
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.ui.layer.NameField
import app.fresence.ui.layer.NameInput
import app.fresence.ui.layer.SaveNameButton
import app.fresence.ui.layer.endsRenameOnTouchOutside
import app.fresence.ui.onboarding.AccountScanScreen
import app.fresence.ui.platform.AppOnly
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.account_rename
import app.fresence.ui.resources.device_unnamed
import app.fresence.ui.resources.devices_feeds_none
import app.fresence.ui.resources.devices_feeds_title
import app.fresence.ui.resources.devices_line_online
import app.fresence.ui.resources.devices_line_seen
import app.fresence.ui.resources.devices_line_this
import app.fresence.ui.resources.devices_reconnect
import app.fresence.ui.resources.devices_reconnect_done
import app.fresence.ui.resources.devices_reconnect_hint
import app.fresence.ui.resources.devices_reconnect_running
import app.fresence.ui.resources.devices_remove
import app.fresence.ui.resources.devices_remove_confirm
import app.fresence.ui.resources.devices_remove_hint
import app.fresence.ui.resources.devices_remove_title
import app.fresence.ui.resources.devices_scope_all
import app.fresence.ui.resources.devices_scope_all_and
import app.fresence.ui.resources.devices_scope_rooms
import app.fresence.ui.resources.link_have_account
import app.fresence.ui.resources.posts_seen_in
import app.fresence.ui.resources.settings_device
import app.fresence.ui.resources.settings_devices
import app.fresence.ui.resources.settings_failed_reconnected
import app.fresence.ui.resources.settings_failed_removed
import app.fresence.ui.resources.settings_failed_renamed
import app.fresence.ui.resources.settings_link_device
import app.fresence.ui.resources.settings_link_device_hint
import app.fresence.ui.resources.status_online
import app.fresence.ui.resources.status_seen
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberDisclosure
import app.fresence.uikit.time.agoText
import fresence.content.v1.DeviceKind
import org.jetbrains.compose.resources.stringResource

private val RingSize = 48.dp
private val RingStroke = 4.dp
private const val FULL_TURN = 360f
private const val RING_START = -90f

@Stable
class DevicesEvents(
    val open: (DeviceId) -> Unit = {},
    val closeSheet: () -> Unit = {},
    val startRename: () -> Unit = {},
    val cancelRename: () -> Unit = {},
    val rename: (String) -> Unit = {},
    val askRemove: () -> Unit = {},
    val cancelRemove: () -> Unit = {},
    val remove: () -> Unit = {},
    val reconnect: () -> Unit = {},
    val startLinking: (camera: Boolean) -> Unit = {},
    val linkTheOtherWay: () -> Unit = {},
    val leaveShownCode: () -> Unit = {},
    val stopLinking: () -> Unit = {},
    val leave: () -> Unit = {},
)

private fun DevicesState.events() = DevicesEvents(
    ::open, ::closeSheet, ::startRename, ::cancelRename, ::rename, ::askRemove, ::cancelRemove, ::remove, ::reconnect, ::startLinking, ::linkTheOtherWay,
    ::leaveShownCode, ::stopLinking, ::leave,
)

@Composable
fun DevicesPage(
    state: DevicesState,
    platform: Platform,
    asDialog: Boolean,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onHaveAccount: (() -> Unit)? = null,
) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    DevicesContent(ui, remember(state) { state.events() }, platform, asDialog, onBack, modifier, onHaveAccount)
}

@Composable
fun DevicesContent(
    ui: DevicesUiState,
    events: DevicesEvents,
    platform: Platform,
    asDialog: Boolean,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onHaveAccount: (() -> Unit)? = null,
) {
    val camera = platform.qrScanner != null
    Crossfade(ui.linking.takeIf { camera }, modifier, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "devices_linking") { full ->
        when (full) {
            is LinkLayer.Scan ->
                AccountScanScreen(full.state, platform, onBack = events.stopLinking, onDone = events.stopLinking, onShowCode = events.linkTheOtherWay)
            is LinkLayer.Show -> ShownAccountCode(full.state, computer = false, events)
            null -> DeviceList(ui, events, platform, asDialog, onBack, onHaveAccount.takeIf { ui.alone })
        }
    }
    if (!camera) {
        when (val link = ui.linking) {
            is LinkLayer.Show -> ShownAccountCode(link.state, computer = true, events)
            is LinkLayer.Scan -> PasteComputerCode(link.state, events)
            null -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceList(ui: DevicesUiState, events: DevicesEvents, platform: Platform, asDialog: Boolean, onBack: (() -> Unit)?, onHaveAccount: (() -> Unit)?) {
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_devices)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            SettingsGroup {
                val count = ui.view.rows.size + 1
                ui.view.rows.forEachIndexed { i, row ->
                    val charge = row.charge()
                    val failure = ui.failure(row.id, DeviceAct.REMOVE)
                    SettingsItem(
                        groupPosition(i, count),
                        { BatteryRing(row.kind, charge, row.isLive) },
                        deviceName(row),
                        failure.reasonOr(presenceLine(row), Res.string.settings_failed_removed),
                        onClick = { events.open(row.id) },
                        failed = failure != null,
                        retry = failure?.retry,
                        trailing = { charge?.let { ChargeText(it, row.isLive) } },
                    )
                }
                if (AppOnly.DEVICE_LINK in platform.appOnly) {
                    AppOnlyItem(GroupPosition.LAST, "add_link", stringResource(Res.string.settings_link_device))
                    return@SettingsGroup
                }
                val rows = count + if (onHaveAccount != null) 1 else 0
                SettingsItem(
                    groupPosition(count - 1, rows),
                    "add_link",
                    IconTone.PRIMARY,
                    stringResource(Res.string.settings_link_device),
                    stringResource(Res.string.settings_link_device_hint),
                    onClick = { events.startLinking(platform.qrScanner != null) },
                )
                onHaveAccount?.let {
                    SettingsItem(GroupPosition.LAST, "login", IconTone.SECONDARY, stringResource(Res.string.link_have_account), null, onClick = it)
                }
            }
        }
    }
    ui.sheetRow?.let { row ->
        DeviceSheetLayer(row, ui, events, dialog = rememberLayoutClass(asDialog) == LayoutClass.DESKTOP)
    }
    (ui.sheet as? DeviceSheet.Removing)?.let {
        ConfirmDialog(
            title = stringResource(Res.string.devices_remove_title, deviceName(it.row)),
            body = stringResource(Res.string.devices_remove_hint),
            confirm = stringResource(Res.string.devices_remove_confirm),
            onConfirm = events.remove,
            onDismiss = events.cancelRemove,
        )
    }
    LeaveEffect(events.leave)
}

@Composable
private fun DeviceSheetLayer(row: DeviceRow, ui: DevicesUiState, events: DevicesEvents, dialog: Boolean) {
    val name = remember(row.id) { NameField() }
    FresenceSheet(
        onDismiss = {
            name.finish()
            events.closeSheet()
        },
        padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        dialog = dialog,
        withKeyboard = true,
    ) {
        DeviceBody(row, ui, events, name)
    }
}

@Composable
private fun DeviceHead(row: DeviceRow, ui: DevicesUiState, events: DevicesEvents, name: NameField) {
    val failure = ui.failure(row.id, DeviceAct.RENAME)
    val shown = name.shown(row.name, failure)
    val style = MaterialTheme.typography.headlineSmall
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        BatteryRing(row.kind, row.charge(), row.isLive)
        Column(Modifier.weight(1f)) {
            if (ui.renaming) {
                NameInput(name, shown, style, events.rename, events.cancelRename, Modifier.fillMaxWidth(), NAME_MAX_LENGTH, lines = 2)
            } else {
                Text(deviceName(row, shown), style = style, maxLines = 2)
            }
            Text(
                failure.reasonOr(deviceLine(row), Res.string.settings_failed_renamed).orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (ui.renaming) SaveNameButton() else RowAction("edit", stringResource(Res.string.account_rename), events.startRename)
    }
}

@Composable
private fun DeviceBody(row: DeviceRow, ui: DevicesUiState, events: DevicesEvents, name: NameField) {
    val feed = ui.sheetFeed
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(Modifier.endsRenameOnTouchOutside(name, LocalFocusManager.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DeviceHead(row, ui, events, name)
        val elements = feed?.elements.orEmpty()
        val scope = feed?.scopeText()
        val lastScope = remember { arrayOf(scope) }
        if (scope != null) lastScope[0] = scope
        val scoped = remember { MutableTransitionState(scope != null && elements.isNotEmpty()) }
        scoped.targetState = scope != null && elements.isNotEmpty()
        val reveal = rememberDisclosure()
        SettingsGroup {
            SettingsItem(
                if (scoped.currentState || scoped.targetState) GroupPosition.FIRST else GroupPosition.SINGLE,
                "sensors",
                IconTone.SECONDARY,
                stringResource(Res.string.devices_feeds_title),
                if (elements.isEmpty()) stringResource(Res.string.devices_feeds_none) else elements.map { sourceName(it) }.joinToString(", "),
                container = container,
            )
            AnimatedVisibility(scoped, enter = reveal.enter, exit = reveal.exit) {
                val seenIn = stringResource(Res.string.posts_seen_in)
                SettingsItem(GroupPosition.LAST, "visibility", IconTone.SECONDARY, seenIn, lastScope[0].orEmpty(), container = container)
            }
        }
        if (!row.isThis) {
            SettingsGroup {
                ReconnectItem(ui.reconnects[row.id], ui.failure(row.id, DeviceAct.RECONNECT), container, events.reconnect)
                SettingsItem(
                    GroupPosition.LAST,
                    "link_off",
                    IconTone.ERROR,
                    stringResource(Res.string.devices_remove),
                    stringResource(Res.string.devices_remove_hint),
                    onClick = events.askRemove,
                    container = container,
                    titleColor = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ReconnectItem(step: Reconnect?, failure: SettingsFailure?, container: Color, onClick: () -> Unit) {
    val summary = when (step) {
        null -> Res.string.devices_reconnect_hint
        Reconnect.RUNNING -> Res.string.devices_reconnect_running
        Reconnect.DONE -> Res.string.devices_reconnect_done
    }
    SettingsItem(
        GroupPosition.FIRST,
        if (step == Reconnect.DONE) "check" else "sync",
        IconTone.SECONDARY,
        stringResource(Res.string.devices_reconnect),
        failure.reasonOr(stringResource(summary), Res.string.settings_failed_reconnected),
        onClick = onClick,
        busy = step == Reconnect.RUNNING,
        container = container,
        failed = failure != null,
        retry = failure?.retry,
    )
}

@Composable
private fun DeviceFeed.scopeText(): String? {
    val rooms = this.rooms.joinToString(", ")
    return when {
        allRooms && rooms.isNotEmpty() -> stringResource(Res.string.devices_scope_all_and, rooms)
        allRooms -> stringResource(Res.string.devices_scope_all)
        rooms.isNotEmpty() -> stringResource(Res.string.devices_scope_rooms, rooms)
        else -> null
    }
}

@Composable
private fun deviceName(row: DeviceRow, shown: String = row.name): String {
    val name = shown.ifBlank { stringResource(Res.string.device_unnamed) }
    return row.number?.takeIf { shown == row.name }?.let { "$name $it" } ?: name
}

private val DeviceRow.isLive: Boolean get() = isThis || presence == DevicePresence.Online

private fun DeviceRow.charge(): Charge? = battery?.let { MeasureReading(fill = it.level, charging = it.charging).charge() }

@Composable
private fun presenceLine(row: DeviceRow): String = when (val presence = row.presence) {
    DevicePresence.This -> stringResource(Res.string.settings_device)
    DevicePresence.Online -> stringResource(Res.string.status_online)
    is DevicePresence.LastSeen -> stringResource(Res.string.status_seen, agoText(presence.at))
    DevicePresence.Unknown -> deviceKindName(row.kind)
}

@Composable
private fun BatteryRing(kind: DeviceKind, charge: Charge?, live: Boolean) {
    val colors = MaterialTheme.colorScheme
    val track = colors.surfaceContainerHighest
    val fill = when {
        !live -> colors.outline
        charge?.low == true -> colors.error
        else -> colors.primary
    }
    Box(Modifier.size(RingSize), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(RingSize)) {
            val stroke = RingStroke.toPx()
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arc = Size(size.width - stroke, size.height - stroke)
            drawCircle(colors.surfaceContainerHigh, radius = size.minDimension / 2 - stroke)
            if (charge != null) {
                drawArc(track, 0f, FULL_TURN, false, topLeft, arc, style = Stroke(stroke))
                drawArc(fill, RING_START, FULL_TURN * charge.fraction, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        DeviceKindGlyph(kind, size = 20.dp, tint = if (live) colors.onSurface else colors.outline)
    }
}

@Composable
private fun ChargeText(charge: Charge, live: Boolean) {
    val colors = MaterialTheme.colorScheme
    val ink = if (live) colors.onSurface else colors.outline
    Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (charge.charging) Symbol(BOLT_SYMBOL, size = 20.dp, tint = ink)
        Text("${charge.percent}%", style = MaterialTheme.typography.headlineSmall, color = ink)
    }
}

@Composable
private fun deviceLine(row: DeviceRow): String {
    val kind = deviceKindName(row.kind)
    return when (val presence = row.presence) {
        DevicePresence.This -> stringResource(Res.string.devices_line_this, kind)
        DevicePresence.Online -> stringResource(Res.string.devices_line_online, kind)
        is DevicePresence.LastSeen -> stringResource(Res.string.devices_line_seen, kind, agoText(presence.at))
        DevicePresence.Unknown -> kind
    }
}
