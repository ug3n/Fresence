package app.fresence.platform.settings

import android.Manifest
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.fresence.R
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.uikit.FilledTonalButton

private data class PermissionRow(val icon: String, val label: Int, val unlocks: Int, val granted: Boolean, val onRequest: () -> Unit)

@Composable
fun DeviceSettings(title: String) {
    val state = rememberPermissions()
    val permissions = state.value
    val request = rememberRuntimeRequest(state::refresh)

    val rows = listOf(
        PermissionRow(
            "notifications",
            R.string.permission_post_notifications,
            R.string.permission_unlocks_post_notifications,
            permissions.postNotifications,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                request(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    )

    val missing = rows.filterNot { it.granted }
    if (missing.isEmpty()) return
    SettingsGroup(title) {
        missing.forEachIndexed { i, row -> PermissionRowView(groupPosition(i, missing.size), row) }
    }
}

@Composable
private fun PermissionRowView(position: GroupPosition, row: PermissionRow) {
    val colors = MaterialTheme.colorScheme
    SettingsItem(
        position,
        row.icon,
        IconTone.ERROR,
        stringResource(row.label),
        stringResource(row.unlocks),
        onClick = row.onRequest,
        trailing = { FilledTonalButton(onClick = row.onRequest) { Text(stringResource(R.string.permission_open)) } },
    )
}
