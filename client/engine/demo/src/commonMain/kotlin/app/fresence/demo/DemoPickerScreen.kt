package app.fresence.demo

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fresence.ui.IconTone
import app.fresence.ui.SettingsColumn
import app.fresence.ui.SettingsGroup
import app.fresence.ui.SettingsItem
import app.fresence.ui.groupPosition
import app.fresence.ui.onboarding.sample.DemoScenario
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_pick_edge
import app.fresence.ui.resources.demo_pick_edge_hint
import app.fresence.ui.resources.demo_pick_regular
import app.fresence.ui.resources.demo_pick_regular_hint
import app.fresence.ui.resources.demo_pick_title
import app.fresence.uikit.BackHandler
import app.fresence.uikit.FresenceTopBar
import org.jetbrains.compose.resources.stringResource

private class DemoRow(val icon: String, val title: String, val hint: String, val onClick: () -> Unit)

@Composable
fun DemoPickerScreen(
    onBack: () -> Unit,
    onStudio: () -> Unit,
    onPick: (DemoScenario) -> Unit,
    modifier: Modifier = Modifier,
    onHaptics: (() -> Unit)? = null,
    onPixelHaptics: (() -> Unit)? = null,
) {
    val rows = listOfNotNull(
        DemoRow("groups", stringResource(Res.string.demo_pick_regular), stringResource(Res.string.demo_pick_regular_hint)) { onPick(DemoScenario.REGULAR) },
        DemoRow("bug_report", stringResource(Res.string.demo_pick_edge), stringResource(Res.string.demo_pick_edge_hint)) { onPick(DemoScenario.EDGE) },
        DemoRow("widgets", "Tile studio", "Every tile state and move", onStudio),
        onHaptics?.let { DemoRow("vibration", "Vibration", "Compare variants, copy a report", it) },
        onPixelHaptics?.let { DemoRow("vibration", "Vibration, Pixel", "Tune Android primitives, copy a report", it) },
    )
    BackHandler(onBack = onBack)
    Scaffold(modifier, topBar = { FresenceTopBar(onBack) { Text(stringResource(Res.string.demo_pick_title)) } }) { padding ->
        SettingsColumn(Modifier.padding(padding)) {
            SettingsGroup {
                rows.forEachIndexed { index, row ->
                    SettingsItem(groupPosition(index, rows.size), row.icon, IconTone.PRIMARY, row.title, row.hint, onClick = row.onClick)
                }
            }
        }
    }
}
