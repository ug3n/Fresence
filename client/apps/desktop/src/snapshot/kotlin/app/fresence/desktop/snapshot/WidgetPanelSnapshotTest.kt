package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.WidgetKind
import app.fresence.desktop.audit.tile
import app.fresence.ui.editor.PanelActions
import app.fresence.ui.editor.PanelContent
import app.fresence.ui.editor.examples
import app.fresence.ui.editor.widgetPanel
import app.fresence.ui.platform.CommandShell
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.local.v1.Command
import org.junit.Rule
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class WidgetPanelSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("client-card-editor#tile-panel/tile-panel")
    fun commandPanelWithLongCommand() = rule.scene(360, 560, 3f) {
        val scheme = fallbackColorScheme(dark = true)
        val widget =
            tile(
                WidgetKind.MEASURE,
                app.fresence.card.geometry.Place(col = 0, row = 0, cols = 2, rows = 1),
                source = "cmd_usd",
                label = "USD",
                icon = "payments",
            )
        val content =
            PanelContent(command = Command(id = "usd", command = USD, interval_s = 30), supportsCommands = true, examples = CommandShell.SH.examples())
        setContent {
            rule.Frame(scheme) {
                CompositionLocalProvider(LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    Column(Modifier.fillMaxSize().background(scheme.surfaceContainerLow).padding(16.dp)) {
                        LazyColumn { widgetPanel(widget, content, PanelActions(onChange = {}), tile = "tile") }
                    }
                }
            }
        }
        waitForIdle()
        with(rule) { snapshot() }
    }

    private companion object {
        const val USD = """curl -s https://www.cbr-xml-daily.ru/daily_json.js | jq -r '.Valute.USD.Value * 100 | round / 100 | "\(.) ₽"'"""
    }
}
