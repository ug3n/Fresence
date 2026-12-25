package app.fresence.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.connect_shell_copied
import app.fresence.ui.resources.connect_shell_copy
import app.fresence.ui.resources.connect_shell_heading
import app.fresence.ui.resources.connect_shell_look_fresence
import app.fresence.ui.resources.connect_shell_look_shell
import app.fresence.ui.resources.connect_shell_note
import app.fresence.ui.resources.connect_shell_title
import app.fresence.uikit.CopiedHold
import app.fresence.uikit.CopySymbol
import app.fresence.uikit.FresenceTopBar
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SegmentedChoice
import app.fresence.uikit.rememberAnswer
import app.fresence.uikit.swapInPlace
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val ColumnWidth = 308.dp
private val ColumnMargin = 16.dp
private val PageWidth = 1180.dp
private val SideBySideFrom = 840.dp
private val StackedDesktopHeight = 396.dp

internal enum class ShellLook(val label: StringResource, val inPrompt: String) {
    FRESENCE(Res.string.connect_shell_look_fresence, "like Fresence"),
    SHELL(Res.string.connect_shell_look_shell, "the style of the shell"),
}

private fun shellPrompt(module: String, look: ShellLook): String = listOf(
    "Add Fresence tiles to my desktop shell's widgets. The Fresence module is in $module (import \"file://$module\"). " +
        "Read $module/guide.md first and follow it.",
    "Look of the built-in tiles: ${look.inPrompt}.",
    "Look at my shell, name the files you will touch, offer ways to pick tiles if the shell has no widget list, " +
        "and wait for my answer. Then wire the module and draw the built-in tiles.",
    "Work on the samples in $module/samples: do not run `fresence get` or `fresence watch` and do not screenshot live cards.",
).joinToString("\n")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun ConnectShellPage(module: String, onBack: () -> Unit) {
    val title = stringResource(Res.string.connect_shell_title)
    var look by rememberSaveable { mutableStateOf(ShellLook.FRESENCE) }
    Scaffold(topBar = { FresenceTopBar(onBack, maxWidth = PageWidth) { Text(title) } }) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (maxWidth >= SideBySideFrom) {
                BesideDesktop(module, look) { look = it }
            } else {
                BelowDesktop(module, look) { look = it }
            }
        }
    }
}

@Composable
private fun BesideDesktop(module: String, look: ShellLook, onLook: (ShellLook) -> Unit) {
    Row(
        Modifier.widthIn(max = PageWidth).fillMaxSize().padding(start = ColumnMargin, end = 24.dp, bottom = ColumnMargin),
        Arrangement.spacedBy(24.dp),
    ) {
        ShellDesktop(look, Modifier.weight(1f).fillMaxHeight())
        Column(Modifier.width(ColumnWidth).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.Center) {
            ConnectPanel(module, look, onLook)
        }
    }
}

@Composable
private fun BelowDesktop(module: String, look: ShellLook, onLook: (ShellLook) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ColumnMargin),
        Arrangement.spacedBy(24.dp),
        Alignment.CenterHorizontally,
    ) {
        ShellDesktop(look, Modifier.fillMaxWidth().height(StackedDesktopHeight))
        ConnectPanel(module, look, onLook, Modifier.widthIn(max = ColumnWidth).fillMaxWidth())
    }
}

@Composable
private fun ConnectPanel(module: String, look: ShellLook, onLook: (ShellLook) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.connect_shell_heading), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(Res.string.connect_shell_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SegmentedChoice(ShellLook.entries, look, { stringResource(it.label) }, stacked = true, onSelect = onLook)
        CopyPromptButton(shellPrompt(module, look))
    }
}

@Composable
private fun CopyPromptButton(prompt: String) {
    val runner = LocalRunner.current
    val copied = rememberAnswer<Unit> { CopiedHold }
    Button(
        onClick = { runner.copy(prompt) { copied.show(Unit) } },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shapes = ButtonDefaults.shapes(),
    ) {
        CopySymbol(copied.value != null, Modifier.padding(end = 8.dp), size = 20.dp)
        AnimatedContent(copied.value != null, transitionSpec = { swapInPlace() }, contentAlignment = Alignment.Center, label = "connect_copy") {
            Text(stringResource(if (it) Res.string.connect_shell_copied else Res.string.connect_shell_copy), textAlign = TextAlign.Center)
        }
    }
}
