package app.fresence.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellPlace
import app.fresence.model.shell.ShellRemoval
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connect_shell_connected
import app.fresence.ui.resources.connect_shell_copied
import app.fresence.ui.resources.connect_shell_copy
import app.fresence.ui.resources.connect_shell_find
import app.fresence.ui.resources.connect_shell_find_any
import app.fresence.ui.resources.connect_shell_list_failed
import app.fresence.ui.resources.connect_shell_open_list
import app.fresence.ui.resources.connect_shell_remove
import app.fresence.ui.resources.connect_shell_remove_agent
import app.fresence.ui.resources.connect_shell_remove_body
import app.fresence.ui.resources.connect_shell_remove_by_hand
import app.fresence.ui.resources.connect_shell_remove_changed
import app.fresence.ui.resources.connect_shell_remove_confirm
import app.fresence.ui.resources.connect_shell_remove_failed
import app.fresence.ui.resources.connect_shell_remove_hint
import app.fresence.ui.resources.connect_shell_remove_title
import app.fresence.ui.resources.connect_shell_step
import app.fresence.uikit.ConfirmDialog
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeKind
import coil3.compose.AsyncImage
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.stringResource

private const val PICTURE_RATIO = 1.1f
private const val REMOVE = "shell-remove"
private val PlacesInARowFrom = 480.dp

@Composable
internal fun ConnectedShell(host: ShellHost, link: ShellLink.Connected) {
    val runner = LocalRunner.current
    val listFailed = stringResource(Res.string.connect_shell_list_failed)
    ShellRow(link.known, stringResource(Res.string.connect_shell_connected))
    SettingsGroup(stringResource(Res.string.connect_shell_find)) { Places(link.known?.find.orEmpty()) }
    if (link.opensList) {
        val open = { runner.runOnce("shell-list", host::openList) { opened -> if (!opened) runner.tell(listFailed, NoticeKind.ERROR) } }
        TallButton(stringResource(Res.string.connect_shell_open_list), open, Modifier.fillMaxWidth(), "widgets")
    }
    Removal(host, link.byHand)
}

@Composable
private fun Removal(host: ShellHost, byHand: Boolean) {
    val runner = LocalRunner.current
    var asking by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf<ShellRemoval.NeedsAgent?>(null) }
    val failed = stringResource(Res.string.connect_shell_remove_failed)
    val remove = {
        runner.runOnce(REMOVE, host::remove) { removal ->
            when (removal) {
                ShellRemoval.Done -> Unit
                ShellRemoval.Failed -> runner.tell(failed, NoticeKind.ERROR)
                is ShellRemoval.NeedsAgent -> left = removal
            }
        }
    }
    SettingsGroup {
        SettingsItem(
            GroupPosition.SINGLE,
            "delete",
            IconTone.NEUTRAL,
            stringResource(Res.string.connect_shell_remove),
            stringResource(Res.string.connect_shell_remove_hint),
            onClick = { if (byHand) remove() else asking = true },
            busy = runner.busy(REMOVE),
        )
    }
    if (asking) {
        ConfirmDialog(
            stringResource(Res.string.connect_shell_remove_title),
            stringResource(Res.string.connect_shell_remove_body),
            stringResource(Res.string.connect_shell_remove_confirm),
            onConfirm = remove,
            onDismiss = { asking = false },
        )
    }
    left?.let { RemovalByAgent(it) { left = null } }
}

@Composable
private fun RemovalByAgent(removal: ShellRemoval.NeedsAgent, onClose: () -> Unit) {
    val runner = LocalRunner.current
    val copied = stringResource(Res.string.connect_shell_copied)
    ConfirmDialog(
        stringResource(Res.string.connect_shell_remove_agent),
        if (removal.files.isEmpty()) {
            stringResource(Res.string.connect_shell_remove_by_hand)
        } else {
            stringResource(Res.string.connect_shell_remove_changed, removal.files.joinToString())
        },
        stringResource(Res.string.connect_shell_copy),
        onConfirm = { runner.copy(removal.prompt) { runner.tell(copied) } },
        onDismiss = onClose,
        destructive = false,
    )
}

@Composable
private fun Places(places: List<ShellPlace>) {
    if (places.isEmpty()) {
        SettingsItem(GroupPosition.SINGLE, "widgets", IconTone.NEUTRAL, stringResource(Res.string.connect_shell_find_any), null)
        return
    }
    BoxWithConstraints {
        if (maxWidth < PlacesInARowFrom) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                places.forEachIndexed { index, place -> Place(index + 1, place, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                places.forEachIndexed { index, place -> Place(index + 1, place, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun Place(step: Int, place: ShellPlace, modifier: Modifier = Modifier) = Column(
    modifier.clip(ShellCorner).background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp),
    Arrangement.spacedBy(12.dp),
) {
    place.picture?.let {
        val framed = Modifier.fillMaxWidth().aspectRatio(PICTURE_RATIO).clip(RoundedCornerShape(16.dp))
        AsyncImage(it.toPath(), null, framed, contentScale = ContentScale.Crop)
    }
    Text(
        stringResource(Res.string.connect_shell_step, step, place.words()),
        Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
}

private fun ShellPlace.words(): String = text[Locale.current.language] ?: text["en"] ?: text.values.firstOrNull().orEmpty()
