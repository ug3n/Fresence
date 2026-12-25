package app.fresence.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.fresence.ui.GroupPosition
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.shortcut_close_window
import app.fresence.ui.resources.shortcut_device_next
import app.fresence.ui.resources.shortcut_device_prev
import app.fresence.ui.resources.shortcut_fullscreen
import app.fresence.ui.resources.shortcut_leave
import app.fresence.ui.resources.shortcut_media_next
import app.fresence.ui.resources.shortcut_media_prev
import app.fresence.ui.resources.shortcut_mouse_back
import app.fresence.ui.resources.shortcut_play_pause
import app.fresence.ui.resources.shortcut_room_next
import app.fresence.ui.resources.shortcut_room_prev
import app.fresence.ui.resources.shortcut_scroll
import app.fresence.ui.resources.shortcut_scroll_edges
import app.fresence.ui.resources.shortcut_scroll_page
import app.fresence.ui.resources.shortcut_send_media
import app.fresence.ui.resources.shortcut_zoom_in
import app.fresence.ui.resources.shortcut_zoom_out
import app.fresence.ui.resources.shortcut_zoom_reset
import app.fresence.ui.resources.shortcuts_group_card
import app.fresence.ui.resources.shortcuts_group_mouse
import app.fresence.ui.resources.shortcuts_group_page
import app.fresence.ui.resources.shortcuts_group_rooms
import app.fresence.ui.resources.shortcuts_group_viewer
import app.fresence.ui.resources.shortcuts_group_window
import app.fresence.ui.resources.shortcuts_title
import app.fresence.uikit.FresenceTopBar
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private class Shortcut(val label: StringResource, val keys: List<String>)

private class ShortcutGroup(val title: StringResource, val shortcuts: List<Shortcut>)

private fun shortcut(label: StringResource, vararg keys: String) = Shortcut(label, keys.toList())

private val ShortcutGroups = listOf(
    ShortcutGroup(
        Res.string.shortcuts_group_card,
        listOf(shortcut(Res.string.shortcut_device_next, "Ctrl", "Tab"), shortcut(Res.string.shortcut_device_prev, "Ctrl", "Shift", "Tab")),
    ),
    ShortcutGroup(
        Res.string.shortcuts_group_rooms,
        listOf(shortcut(Res.string.shortcut_room_next, "Ctrl", "PgDn"), shortcut(Res.string.shortcut_room_prev, "Ctrl", "PgUp")),
    ),
    ShortcutGroup(
        Res.string.shortcuts_group_window,
        listOf(
            shortcut(Res.string.shortcut_zoom_in, "Ctrl", "="),
            shortcut(Res.string.shortcut_zoom_out, "Ctrl", "-"),
            shortcut(Res.string.shortcut_zoom_reset, "Ctrl", "0"),
            shortcut(Res.string.shortcut_send_media, "Ctrl", "V"),
            shortcut(Res.string.shortcut_close_window, "Ctrl", "W"),
        ),
    ),
    ShortcutGroup(
        Res.string.shortcuts_group_viewer,
        listOf(
            shortcut(Res.string.shortcut_play_pause, "Space"),
            shortcut(Res.string.shortcut_media_prev, "←"),
            shortcut(Res.string.shortcut_media_next, "→"),
            shortcut(Res.string.shortcut_fullscreen, "F"),
            shortcut(Res.string.shortcut_leave, "Esc"),
        ),
    ),
    ShortcutGroup(
        Res.string.shortcuts_group_page,
        listOf(
            shortcut(Res.string.shortcut_scroll, "↑", "↓"),
            shortcut(Res.string.shortcut_scroll_page, "PgUp", "PgDn"),
            shortcut(Res.string.shortcut_scroll_edges, "Home", "End"),
        ),
    ),
    ShortcutGroup(
        Res.string.shortcuts_group_mouse,
        listOf(shortcut(Res.string.shortcut_mouse_back, "Mouse 4")),
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ShortcutsScreen(onBack: () -> Unit) {
    Scaffold(topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.shortcuts_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            ShortcutGroups.forEach { group ->
                SettingsGroup(stringResource(group.title)) {
                    group.shortcuts.forEachIndexed { index, shortcut ->
                        ShortcutRow(groupPosition(index, group.shortcuts.size), shortcut)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutRow(position: GroupPosition, shortcut: Shortcut) {
    Surface(Modifier.fillMaxWidth(), shape = position.shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(shortcut.label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                shortcut.keys.forEach { KeyCap(it) }
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun KeyCap(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge)
    }
}
