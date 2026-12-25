package app.fresence.ui.app

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import app.fresence.ui.layer.OverlayLayer
import app.fresence.ui.layer.OverlayLayers
import app.fresence.uikit.FresenceDialog
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notices
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun WithRunner(body: @Composable (Notices, CoroutineScope) -> Unit) {
    val scope = rememberCoroutineScope()
    val runner = rememberRunner(scope)
    CompositionLocalProvider(LocalRunner provides runner) { body(runner.notices, scope) }
}

internal fun overlayScene(layer: OverlayLayer, notices: Notices, open: () -> Boolean = { true }, closing: () -> Boolean = { false }): OverlayLayers {
    val body: @Composable () -> Unit = { Text("body") }
    return when (layer) {
        OverlayLayer.NOTICE -> OverlayLayers(notices)
        OverlayLayer.DIALOG -> OverlayLayers(notices, dialogs = { if (open()) FresenceDialog(onDismissRequest = {}, confirmButton = {}, text = body) })
        OverlayLayer.SHEET -> OverlayLayers(notices, sheets = { if (open()) FresenceSheet(onDismiss = {}, closing = closing()) { body() } })
        OverlayLayer.REPORT -> OverlayLayers(notices, report = { if (open()) FresenceSheet(onDismiss = {}, closing = closing()) { body() } })
    }
}
