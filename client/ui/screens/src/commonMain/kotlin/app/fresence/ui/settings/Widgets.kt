package app.fresence.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.SettingsColumn
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.avatar.rememberAvatarImage
import app.fresence.ui.model.Presence
import app.fresence.ui.platform.HomeTile
import app.fresence.ui.platform.HomeTileChoice
import app.fresence.ui.platform.HomeTileStill
import app.fresence.ui.platform.HomeWidget
import app.fresence.ui.platform.HomeWidgets
import app.fresence.ui.platform.Pinning
import app.fresence.ui.platform.WidgetTarget
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.settings_widgets
import app.fresence.ui.resources.widgets_manual_body
import app.fresence.ui.resources.widgets_manual_drag
import app.fresence.ui.resources.widgets_manual_hold
import app.fresence.ui.resources.widgets_manual_open
import app.fresence.ui.resources.widgets_manual_title
import app.fresence.ui.resources.widgets_no_friends
import app.fresence.ui.resources.widgets_no_rooms
import app.fresence.ui.resources.widgets_no_tiles
import app.fresence.ui.resources.widgets_pick_friend
import app.fresence.ui.resources.widgets_pick_room
import app.fresence.ui.resources.widgets_pin
import app.fresence.uikit.Button
import app.fresence.uikit.FilterChip
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val ManualSteps = listOf(Res.string.widgets_manual_hold, Res.string.widgets_manual_open, Res.string.widgets_manual_drag)

private val PreviewShape = RoundedCornerShape(20.dp)

private val CardShape = RoundedCornerShape(28.dp)

private val CardGap = 12.dp

private val PageRows = listOf(
    listOf(HomeWidget.FRIENDS),
    listOf(HomeWidget.PHOTOS, HomeWidget.TILE),
    listOf(HomeWidget.FRIEND),
    listOf(HomeWidget.ME),
)

@Composable
fun WidgetsPage(widgets: HomeWidgets, state: WidgetsState, onBack: () -> Unit) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    WidgetsContent(widgets, ui.targets, onBack)
}

@Composable
fun WidgetsContent(widgets: HomeWidgets, targets: WidgetTargets, onBack: () -> Unit, modifier: Modifier = Modifier) {
    var opened by rememberSaveable { mutableStateOf<HomeWidget?>(null) }
    var manual by rememberSaveable { mutableStateOf(false) }
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_widgets)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            Column(verticalArrangement = Arrangement.spacedBy(CardGap)) {
                for (row in PageRows) {
                    Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(CardGap)) {
                        for (widget in row) WidgetCard(widgets, widget, Modifier.weight(widget.previewAspect).fillMaxHeight()) { opened = widget }
                    }
                }
            }
        }
    }
    opened?.let { widget ->
        HomeWidgetSheet(widgets, widget, targets, onDismiss = { opened = null }) {
            opened = null
            manual = it == Pinning.UNSUPPORTED
        }
    }
    if (manual) PinManuallySheet { manual = false }
}

@Composable
@Suppress("ktlint:compose:lambda-param-event-trailing", "ktlint:compose:modifier-without-default-check")
private fun WidgetCard(widgets: HomeWidgets, widget: HomeWidget, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(CardShape).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        widgets.Preview(widget, Modifier.fillMaxWidth().aspectRatio(widget.previewAspect).clip(RoundedCornerShape(16.dp)))
        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)) {
            Text(widgets.title(widget), style = MaterialTheme.typography.titleMedium)
            Text(widgets.description(widget), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun PreviewBox(widgets: HomeWidgets, widget: HomeWidget, modifier: Modifier) {
    PreviewBox(modifier) { widgets.Preview(widget, Modifier.padding(12.dp)) }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun PreviewBox(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, PreviewShape), contentAlignment = Alignment.Center) { content() }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:compose:parameter-naming")
fun HomeWidgetSheet(widgets: HomeWidgets, widget: HomeWidget, targets: WidgetTargets, onDismiss: () -> Unit, onPinned: (Pinning) -> Unit) =
    FresenceSheet(onDismiss, spacing = 12.dp) {
        val (rooms, friends, tiles) = targets
        val choices = when (widget.target) {
            WidgetTarget.ROOM -> rooms.map { it.id }
            WidgetTarget.FRIEND -> friends.map { it.id }
            WidgetTarget.TILE -> tiles.map { it.key }
            WidgetTarget.NONE -> emptyList()
        }
        var target by rememberSaveable(widget) { mutableStateOf(choices.firstOrNull()) }
        val runner = LocalRunner.current
        val tile = tiles.firstOrNull { it.key == target }
        if (tile != null) {
            PreviewBox(Modifier.height(200.dp)) { HomeTileStill(tile, Modifier.padding(16.dp), corner = 24.dp) }
        } else {
            PreviewBox(widgets, widget, Modifier.heightIn(min = 120.dp, max = 200.dp))
        }
        Column {
            Text(widgets.title(widget), style = MaterialTheme.typography.titleLarge)
            Text(widgets.description(widget), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (widget.target) {
            WidgetTarget.ROOM -> if (rooms.isEmpty()) {
                Missing(Res.string.widgets_no_rooms)
            } else {
                ChoiceLabel(Res.string.widgets_pick_room)
                RoomChoices(rooms, target) { target = it }
            }
            WidgetTarget.FRIEND -> if (friends.isEmpty()) {
                Missing(Res.string.widgets_no_friends)
            } else {
                ChoiceLabel(Res.string.widgets_pick_friend)
                FriendChoices(friends, target) { target = it }
            }
            WidgetTarget.TILE -> if (tiles.isEmpty()) {
                Missing(Res.string.widgets_no_tiles)
            } else {
                TileChoices(tiles, target) { target = it }
            }
            WidgetTarget.NONE -> {}
        }
        Button(
            onClick = { runner.runOnce("widget_pin", { widgets.pin(widget, target) }, onResult = onPinned) },
            enabled = widget.target == WidgetTarget.NONE || target != null,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp).heightIn(min = 56.dp),
            shapes = ButtonDefaults.shapes(),
        ) { Text(stringResource(Res.string.widgets_pin)) }
    }

@Composable
private fun ChoiceLabel(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Missing(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoomChoices(rooms: List<WidgetRoom>, selected: String?, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (room in rooms) {
            FilterChip(
                selected = room.id == selected,
                leadingIcon = if (room.id == selected) ({ Symbol("check", size = FilterChipDefaults.IconSize) }) else null,
                onClick = { onSelect(room.id) },
                label = { Text(room.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
            )
        }
    }
}

@Composable
private fun FriendChoices(friends: List<WidgetFriend>, selected: String?, onSelect: (String) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.horizontalScrollWithWheel(scroll), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (friend in friends) {
            val chosen = friend.id == selected
            val accent = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).clickable { onSelect(friend.id) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(52.dp).then(if (chosen) Modifier.border(2.dp, accent, CircleShape) else Modifier).padding(4.dp)) {
                    Avatar(friend.name, Presence.Online, 44.dp, image = rememberAvatarImage(friend.avatar?.bytes))
                }
                Text(friend.name, style = MaterialTheme.typography.labelMedium, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TileChoices(tiles: List<HomeTile>, selected: String?, onSelect: (String) -> Unit) {
    Row(Modifier.horizontalScrollWithWheel(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tile in tiles) HomeTileChoice(tile, tile.key == selected, onClick = { onSelect(tile.key) })
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun PinManuallySheet(onDismiss: () -> Unit) = FresenceSheet(onDismiss, spacing = 12.dp) {
    Column {
        Text(stringResource(Res.string.widgets_manual_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(Res.string.widgets_manual_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ManualSteps.forEachIndexed { i, text ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("${i + 1}", style = MaterialTheme.typography.titleMedium) }
            }
            Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
    }
}
