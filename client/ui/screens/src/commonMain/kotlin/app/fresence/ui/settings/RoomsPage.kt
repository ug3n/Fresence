package app.fresence.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.model.RoomId
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.member_unnamed
import app.fresence.ui.resources.room_broken_hint
import app.fresence.ui.resources.roomslist_nobody
import app.fresence.ui.resources.roomslist_online
import app.fresence.ui.resources.roomslist_online_more
import app.fresence.ui.resources.settings_rooms
import app.fresence.ui.settings.RoomsListState
import app.fresence.ui.settings.RoomsListUiState
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.Symbol
import org.jetbrains.compose.resources.stringResource

private const val ALL_NAMES_UP_TO = 3
private const val NAMES_WITH_MORE = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsPage(state: RoomsListState, onBack: (() -> Unit)?, onOpen: (RoomId) -> Unit, modifier: Modifier = Modifier) {
    val ui by state.uiState.collectAsStateWithLifecycle()
    RoomsContent(ui, onBack, onOpen, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsContent(ui: RoomsListUiState, onBack: (() -> Unit)?, onOpen: (RoomId) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        FresenceTopBar(onBack) { Text(stringResource(Res.string.settings_rooms)) }
        SettingsColumn(Modifier) {
            SettingsGroup {
                val rows = ui.rows
                rows.forEachIndexed { i, row ->
                    SettingsItem(
                        groupPosition(i, rows.size),
                        "group",
                        IconTone.SECONDARY,
                        row.name,
                        if (row.broken) stringResource(Res.string.room_broken_hint) else onlineLine(row.online),
                        onClick = { onOpen(row.id) },
                        navigates = !row.broken,
                        summaryColor = if (row.broken) MaterialTheme.colorScheme.error else Color.Unspecified,
                        trailing = { if (row.broken) Symbol("link_off", size = 22.dp, tint = MaterialTheme.colorScheme.error) },
                    )
                }
            }
        }
    }
}

@Composable
private fun onlineLine(online: List<String?>): String {
    if (online.isEmpty()) return stringResource(Res.string.roomslist_nobody)
    val unnamed = stringResource(Res.string.member_unnamed)
    val names = online.map { it ?: unnamed }
    if (names.size <= ALL_NAMES_UP_TO) return stringResource(Res.string.roomslist_online, names.joinToString(", "))
    return stringResource(Res.string.roomslist_online_more, names.take(NAMES_WITH_MORE).joinToString(", "), names.size - NAMES_WITH_MORE)
}
