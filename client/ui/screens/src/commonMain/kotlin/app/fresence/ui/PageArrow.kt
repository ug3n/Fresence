package app.fresence.ui

import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip

@Composable
internal fun PageArrow(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) = Tooltip(description) {
    FilledTonalIconButton(onClick, enabled = enabled, shapes = IconButtonDefaults.shapes()) { Symbol(symbol, contentDescription = description) }
}
