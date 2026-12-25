package app.fresence.ui.layer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Notices

internal enum class OverlayLayer { NOTICE, DIALOG, SHEET, REPORT }

internal val OverlayLayer.label: String
    get() = when (this) {
        OverlayLayer.NOTICE -> "notice"
        OverlayLayer.DIALOG -> "dialog"
        OverlayLayer.SHEET -> "sheet"
        OverlayLayer.REPORT -> "report"
    }

internal data class OverlayLayers(
    val notices: Notices,
    val dialogs: @Composable () -> Unit = {},
    val sheets: @Composable () -> Unit = {},
    val report: @Composable () -> Unit = {},
)

@Composable
internal fun OverlayHost(layers: OverlayLayers, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize()) {
        content()
        for (layer in OverlayLayer.entries) {
            when (layer) {
                OverlayLayer.NOTICE -> NoticeHost(layers.notices)
                OverlayLayer.DIALOG -> layers.dialogs()
                OverlayLayer.SHEET -> layers.sheets()
                OverlayLayer.REPORT -> layers.report()
            }
        }
    }
}
