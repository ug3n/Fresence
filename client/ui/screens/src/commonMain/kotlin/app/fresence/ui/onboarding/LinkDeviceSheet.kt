package app.fresence.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.ui.BusyLabel
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.rememberLayoutClass
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.device_link_confirm_body
import app.fresence.ui.resources.device_link_confirm_title
import app.fresence.ui.resources.device_link_confirm_yes
import app.fresence.ui.resources.join_not_now
import app.fresence.uikit.Button
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.HapticOnChange
import app.fresence.uikit.OutlinedButton
import org.jetbrains.compose.resources.stringResource

private val SheetButtonHeight = 56.dp

// A new device's link opened from outside, by the phone camera or a click: the owner compares the pictures and confirms.
@Composable
fun LinkDeviceSheet(state: LinkDeviceState, platform: Platform, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val dialog = rememberLayoutClass(platform.hasHover) == LayoutClass.DESKTOP
    val ui by state.ui.collectAsStateWithLifecycle()
    HapticOnChange(ui.outcome())
    val padding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp)
    FresenceSheet(onDismiss, dismissible = ui.dismissible, padding = padding, spacing = 0.dp, modifier = modifier, dialog = dialog) {
        LinkDeviceSheetContent(ui, onConfirm = state::add, onDismiss = onDismiss)
    }
}

@Suppress("ktlint:compose:modifier-missing-check")
@Composable
fun ColumnScope.LinkDeviceSheetContent(ui: LinkDeviceUi, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(stringResource(Res.string.device_link_confirm_title), style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(8.dp))
    Text(stringResource(Res.string.device_link_confirm_body), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
    Spacer(Modifier.height(20.dp))
    LinkPictureRow(
        ui.input,
        Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(24.dp)).padding(vertical = 20.dp),
        arrangement = Arrangement.SpaceEvenly,
    )
    ui.problem?.let {
        Spacer(Modifier.height(12.dp))
        Text(stringResource(problemText(it)), style = MaterialTheme.typography.bodyMedium, color = colors.error)
    }
    Spacer(Modifier.height(24.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = onDismiss,
            enabled = ui.dismissible,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.weight(1f).heightIn(min = SheetButtonHeight),
        ) {
            Text(stringResource(Res.string.join_not_now))
        }
        Button(onClick = onConfirm, enabled = ui.canAdd, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f).heightIn(min = SheetButtonHeight)) {
            BusyLabel(ui.busy, stringResource(Res.string.device_link_confirm_yes))
        }
    }
}
