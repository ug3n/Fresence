package app.fresence.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.fresence.desktop.linux.AutostartHint
import app.fresence.desktop.os.osCapabilities
import app.fresence.desktop.start.Launchers
import app.fresence.model.AppModel
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SwitchItem
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.settings_autostart
import app.fresence.ui.resources.settings_autostart_summary
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.IconButton
import app.fresence.uikit.Tooltip
import app.fresence.uikit.clipEntryOf
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.resources.action_copied
import app.fresence.uikit.resources.action_copy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import app.fresence.uikit.resources.Res as KitRes

private const val ENTRY_FILE = "fresence.desktop"
private const val TRAY_ARGUMENT = "--tray"
private const val HIDDEN_ENTRY = "Hidden=true"
private const val EXEC_RESERVED = " \t\n\"'\\><~|&;$*?#()`"
private const val EXEC_ESCAPED = "\"`$\\"
private const val SHELL_SAFE = "-_./:@%+=,"

enum class AutostartState { ENABLED, DISABLED, ABSENT }

class Autostart internal constructor(
    dir: Path,
    private val launchers: Launchers,
    private val arrangeDesktop: (Path, String, String, Boolean) -> AutostartHint?,
) {
    private val file = dir.resolve(ENTRY_FILE)
    private val current = MutableStateFlow(read())
    val state: StateFlow<AutostartState> = current

    fun setEnabled(enabled: Boolean) {
        try {
            Files.createDirectories(file.parent)
            Files.writeString(file, entry(launchers.tray.toString(), enabled))
        } catch (e: IOException) {
            ProcessLog.warn("desktop_autostart_write_failed", cause = e)
        }
        current.value = read()
        arrange()
    }

    fun enableIfUndecided() {
        if (read() == AutostartState.ABSENT) setEnabled(true)
    }

    private fun followTrayLauncher() {
        val wanted = entry(launchers.tray.toString(), enabled = true)
        val writtenByTheApp = listOf(launchers.window, launchers.trayFile).map { entry(it.toString(), enabled = true) }
        try {
            if (!Files.exists(file)) return
            val text = Files.readString(file)
            if (text != wanted && text in writtenByTheApp) Files.writeString(file, wanted)
        } catch (e: IOException) {
            ProcessLog.warn("desktop_autostart_write_failed", cause = e)
        }
    }

    suspend fun start(model: Flow<AppModel>) {
        withContext(Dispatchers.IO) { followTrayLauncher() }
        arranged()
        model.first { it.me != null }
        withContext(Dispatchers.IO) { enableIfUndecided() }
    }

    internal suspend fun arranged(): AutostartHint? = withContext(Dispatchers.IO) { arrange() }

    private fun arrange(): AutostartHint? = arrangeDesktop(file, launchers.tray.toString(), TRAY_ARGUMENT, current.value == AutostartState.ENABLED)

    private fun read(): AutostartState {
        if (!Files.exists(file)) return AutostartState.ABSENT
        return try {
            if (Files.readAllLines(file).any { it.trim() == HIDDEN_ENTRY }) AutostartState.DISABLED else AutostartState.ENABLED
        } catch (e: IOException) {
            ProcessLog.warn("desktop_autostart_read_failed", cause = e)
            AutostartState.DISABLED
        }
    }
}

internal fun systemAutostart(): Autostart? {
    val autostart = osCapabilities.autostart ?: return null
    return autostart(Launchers.running() ?: return null)
}

internal fun entry(launcher: String, enabled: Boolean): String = buildString {
    appendLine("[Desktop Entry]")
    appendLine("Type=Application")
    appendLine("Name=Fresence")
    appendLine("Exec=${execArgument(launcher).replace("\\", "\\\\")} $TRAY_ARGUMENT")
    appendLine("Terminal=false")
    if (!enabled) appendLine(HIDDEN_ENTRY)
}

internal fun execArgument(argument: String): String {
    val literal = argument.replace("%", "%%")
    if (literal.none { it in EXEC_RESERVED }) return literal
    return literal.map { if (it in EXEC_ESCAPED) "\\$it" else it.toString() }.joinToString("", prefix = "\"", postfix = "\"")
}

internal fun shellWord(word: String): String =
    if (word.isNotEmpty() && word.all { it.isLetterOrDigit() && it.code < 128 || it in SHELL_SAFE }) word else "'" + word.replace("'", "'\\''") + "'"

@Composable
internal fun AutostartRows(autostart: Autostart) {
    val scope = rememberCoroutineScope()
    val enabled = autostart.state.collectAsState().value == AutostartState.ENABLED
    val hint by produceState<AutostartHint?>(null, autostart) { value = autostart.arranged() }
    val toggle: (Boolean) -> Unit = { on -> scope.launch(Dispatchers.IO) { autostart.setEnabled(on) } }
    SwitchItem(
        if (hint != null) GroupPosition.FIRST else GroupPosition.SINGLE,
        "login",
        IconTone.PRIMARY,
        stringResource(Res.string.settings_autostart),
        stringResource(hint?.summary ?: Res.string.settings_autostart_summary),
        enabled,
        toggle,
        onClick = { toggle(!enabled) },
    )
    hint?.let { AutostartLine(it) }
}

@Composable
private fun AutostartLine(hint: AutostartHint) {
    val line = hint.line
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val copied = rememberAnswer<Unit> { CopiedHold }
    val scope = rememberCoroutineScope()
    val label = stringResource(if (copied.value != null) KitRes.string.action_copied else KitRes.string.action_copy)
    Surface(shape = GroupPosition.LAST.shape, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(hint.hint), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(8.dp), color = colors.surfaceContainerHighest, modifier = Modifier.weight(1f)) {
                    Text(line, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                Tooltip(label) {
                    IconButton(onClick = {
                        scope.launch {
                            clipboard.setClipEntry(clipEntryOf(line))
                            copied.show(Unit)
                        }
                    }) {
                        CopySymbol(copied.value != null, size = 20.dp, contentDescription = label)
                    }
                }
            }
        }
    }
}
