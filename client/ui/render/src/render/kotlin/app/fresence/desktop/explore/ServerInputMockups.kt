package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveMockup
import app.fresence.desktop.settle
import app.fresence.ui.GroupPosition
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.uikit.FieldShape
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Symbol
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val KEYBOARD_DP = 336
private const val SCALE = 2f
private const val ADDRESS = "fresence.example.com"
private const val PROBLEM = "Cannot reach this server"

// Where "Your own server" asks for its address: a bottom sheet as today, a dialog, a page of its own (`server-input/`).
class ServerInputMockups {
    @Composable
    private fun Field(problem: Boolean, modifier: Modifier = Modifier) = OutlinedTextField(
        ADDRESS,
        onValueChange = {},
        modifier = modifier.fillMaxWidth(),
        label = { Text("Server address") },
        leadingIcon = { Symbol("dns", size = 24.dp) },
        trailingIcon = if (problem) ({ Symbol("error", size = 24.dp, tint = MaterialTheme.colorScheme.error) }) else null,
        isError = problem,
        supportingText = if (problem) ({ Text(PROBLEM) }) else null,
        singleLine = true,
        shape = FieldShape,
    )

    @Composable
    private fun UseButton() = Button(onClick = {}, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text("Use this server", style = MaterialTheme.typography.titleMedium)
    }

    @Composable
    private fun BoxScope.Keyboard() = Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(KEYBOARD_DP.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        Alignment.Center,
    ) { Text("keyboard", color = MaterialTheme.colorScheme.outline) }

    @Composable
    private fun About() = Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp)) {
        Bar("About Fresence")
        SettingsGroup("Feedback") {
            SettingsItem(GroupPosition.FIRST, "bug_report", IconTone.PRIMARY, "Report a problem", "A bug or an idea, logs if you want", onClick = {})
            SettingsItem(GroupPosition.LAST, "forum", IconTone.PRIMARY, "My reports", "4 updates", onClick = {})
        }
        SettingsGroup("Technical") {
            SettingsItem(GroupPosition.FIRST, "license", IconTone.NEUTRAL, "Open source licenses", "Libraries and fonts in the app", onClick = {})
            SettingsItem(GroupPosition.LAST, "dns", IconTone.NEUTRAL, "Server", ADDRESS, onClick = {})
        }
    }

    @Composable
    private fun Bar(title: String) = Row(Modifier.height(64.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Symbol("arrow_back", Modifier.size(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
    }

    @Composable
    private fun OverAbout(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
        About()
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        Box(Modifier.fillMaxWidth().height((HEIGHT_DP - KEYBOARD_DP).dp), content = content)
        Keyboard()
    }

    @Composable
    private fun Sheet(problem: Boolean) = OverAbout {
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Your own server", style = MaterialTheme.typography.headlineSmall)
                Field(problem)
                UseButton()
            }
        }
    }

    @Composable
    private fun Dialog(problem: Boolean) = OverAbout {
        Surface(
            Modifier.align(Alignment.Center).padding(horizontal = 24.dp).fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Your own server", style = MaterialTheme.typography.headlineSmall)
                Field(problem)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = {}) { Text("Cancel") }
                    TextButton(onClick = {}) { Text("Use this server") }
                }
            }
        }
    }

    @Composable
    private fun Page(problem: Boolean) = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Bar("Your own server")
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Field(problem)
                UseButton()
            }
        }
        Keyboard()
    }

    private fun shoot(name: String, content: @Composable () -> Unit) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(
                LocalNow provides remember { mutableStateOf(DEMO_START) },
                LocalRunner provides rememberRunner(scope),
                LocalContentColor provides scheme.onSurface,
            ) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) { content() }
            }
        }.use { scene -> saveMockup("server-input/$name", scene.settle()) }

    @Test
    fun options() = listOf(false to "typing", true to "error").forEach { (problem, state) ->
        shoot("sheet-$state") { Sheet(problem) }
        shoot("dialog-$state") { Dialog(problem) }
        shoot("page-$state") { Page(problem) }
    }
}
